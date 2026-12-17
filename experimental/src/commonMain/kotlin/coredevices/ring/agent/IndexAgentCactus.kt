package coredevices.ring.agent

import co.touchlab.kermit.Logger
import com.cactus.cactusComplete
import com.cactus.cactusInit
import com.cactus.cactusSetBackend
import com.cactus.isCactusSupported
import coredevices.indexai.agent.AgentToolCall
import coredevices.indexai.agent.ToolCallingAgent
import coredevices.indexai.agent.ToolDeclarationRecord
import coredevices.indexai.data.entity.ConversationMessageDocument
import coredevices.indexai.data.entity.FunctionToolCall
import coredevices.indexai.data.entity.MessageRole
import coredevices.indexai.data.entity.ToolCall
import coredevices.mcp.SessionContext
import coredevices.mcp.client.McpSession
import coredevices.mcp.client.McpSessionTool
import coredevices.ring.agent.toolschema.localModelSchemaCheckpoint
import coredevices.ring.model.CactusModelProvider
import coredevices.ring.transcription.InferenceBoostProvider
import coredevices.toolschema.LocalModelTool
import coredevices.util.CoreConfigFlow
import coredevices.ring.transcription.NoOpInferenceBoostProvider
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import kotlin.time.Clock

class IndexAgentCactus(
    private val modelProvider: CactusModelProvider,
    conversation: List<ConversationMessageDocument>,
    private val inferenceBoost: InferenceBoostProvider = NoOpInferenceBoostProvider()
) : KoinComponent, ToolCallingAgent(conversation) {
    override val label = "Cactus"
    override val isCloud = false

    companion object {
        /** Prefix of `language_model_used` on assistant messages this agent produced. */
        const val LANGUAGE_MODEL_PREFIX = "cactus-"

        // Shared across instances: agents are created per recording and the native model is never freed.
        private val agentMutex = Mutex()
        private var modelHandle: Long = 0L
    }

    override val logger = Logger.withTag("AgentCactus")

    override suspend fun prepare() {
        agentMutex.withLock {
            if (modelHandle == 0L) {
                if (!isCactusSupported()) throw IllegalStateException("CactusAgent unavailable on this CPU")
                logger.d { "Initializing CactusAgent for the first time..." }
                val initStart = Clock.System.now()
                val modelPath = modelProvider.getLMModelPath()
                cactusSetBackend("cpu")
                modelHandle = cactusInit(modelPath, null, false)
                val initDuration = Clock.System.now() - initStart
                logger.i { "CactusAgent model initialized: $modelPath in $initDuration" }
            }
        }
    }

    /** Cactus tools JSON plus the short-name -> integration-name map for mapping calls back. */
    private fun prepareTools(tools: List<McpSessionTool>): LocalAgentTools {
        val prepared = localAgentTools(localModelSchemaCheckpoint.tools, tools)
        prepared.parentMap.forEach { (toolName, parentName) ->
            logger.i { "CactusAgent tool available: $parentName.$toolName" }
        }
        return prepared
    }

    override fun declaredTools(tools: List<McpSessionTool>): List<ToolDeclarationRecord> =
        localModelSchemaCheckpoint.tools.offeredBy(tools).map { ToolDeclarationRecord(it.servlet, it.toToolDefinition()) }

    override suspend fun runInference(
        input: String,
        history: List<ConversationMessageDocument>,
        tools: List<McpSessionTool>,
        mcpSession: McpSession,
        sessionContext: SessionContext,
        includePromptsFromMcps: Map<String, Set<String>>
    ): ConversationMessageDocument {
        logger.i { "CactusAgent received input: ${if (get<CoreConfigFlow>().value.obfuscateSensitiveLogs) "[${input.length} chars redacted]" else input}" }

        val handle = modelHandle
        if (handle == 0L) throw IllegalStateException("CactusAgent model not initialized")

        val messagesJson = buildJsonArray {
            add(buildJsonObject {
                put("role", "user")
                put("content", input)
            })
        }.toString()

        val optionsJson = buildJsonObject {
            put("max_tokens", 256)
            put("temperature", 0.0)
            put("tool_rag_top_k", 0)
        }.toString()

        val preparedTools = prepareTools(tools)
        val resultJson = agentMutex.withLock {
            inferenceBoost.acquire()
            try {
                cactusComplete(handle, messagesJson, optionsJson, preparedTools.toolsJson, null)
            } finally {
                inferenceBoost.release()
            }
        }

        val resultObj = Json.parseToJsonElement(resultJson).jsonObject
        val resultText = resultObj["response"]?.jsonPrimitive?.content ?: ""
        val functionCalls = resultObj["function_calls"]?.jsonArray

        // Model returns SHORT names; map back to composite "parent.short".
        val parsed: List<Pair<String, JsonObject?>> = functionCalls?.mapNotNull { callElement ->
            val call = callElement.jsonObject
            val shortName = call["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val parent = preparedTools.parentMap[shortName]
            if (parent == null) {
                logger.w { "Unknown tool name from model: $shortName" }
                return@mapNotNull null
            }
            "$parent.$shortName" to call["arguments"]?.jsonObject
        } ?: emptyList()

        return ConversationMessageDocument(
            role = MessageRole.assistant,
            content = resultText.ifBlank { null },
            tool_calls = parsed.map { (name, args) ->
                ToolCall(
                    id = name,
                    type = "function",
                    function = FunctionToolCall(name = name, arguments = args.toString())
                )
            },
            language_model_used = LANGUAGE_MODEL_PREFIX + modelProvider.getLMModelPath().substringAfterLast("/")
        )
    }

    // Cactus already mapped SHORT -> composite "parent.short" while building the
    // assistant message; just split it back out for dispatch.
    override fun decodeToolCalls(
        assistantMessage: ConversationMessageDocument
    ): List<AgentToolCall> {
        return (assistantMessage.tool_calls ?: emptyList()).mapNotNull { call ->
            val name = call.function?.name ?: call.id
            val parts = name.split(".", limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val arguments = call.function?.arguments
                ?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
                as? JsonObject ?: JsonObject(emptyMap())
            AgentToolCall(
                id = call.id,
                integrationName = parts[0],
                toolName = parts[1],
                arguments = arguments
            )
        }
    }
}
