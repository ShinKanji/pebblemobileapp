package coredevices.ring.agent

import co.touchlab.kermit.Logger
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
import coredevices.util.CoreConfigFlow
import coredevices.util.transcription.LmMessage
import coredevices.util.transcription.LocalLmEngine
import coredevices.util.transcription.LocalLmEngines
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

/**
 * On-device Index agent backed by GenieX. The model is a user-imported LLM; tool calls are
 * parsed from the assistant text produced through the chat template's tool grammar.
 */
class IndexAgentGenieX(
    private val lmEngines: LocalLmEngines,
    conversation: List<ConversationMessageDocument>,
) : KoinComponent, ToolCallingAgent(conversation) {
    override val label = "GenieX"
    override val isCloud = false
    override val logger = Logger.withTag("AgentGenieX")

    companion object {
        /** Prefix of `language_model_used` on assistant messages this agent produced. */
        const val LANGUAGE_MODEL_PREFIX = "geniex-"
        private const val MAX_TOKENS = 256
        private val toolCallRegex =
            Regex("<tool_call>\\s*(\\{.*?})\\s*</tool_call>", RegexOption.DOT_MATCHES_ALL)
    }

    private val lmConfig get() = get<CoreConfigFlow>().value.lmConfig

    private fun engine(): LocalLmEngine? = lmEngines.resolve(lmConfig.engineId)

    override suspend fun prepare() {
        val engine = engine()
        if (engine == null || !engine.isAvailable()) {
            throw IllegalStateException("GenieX agent unavailable on this device")
        }
    }

    override suspend fun runInference(
        input: String,
        history: List<ConversationMessageDocument>,
        tools: List<McpSessionTool>,
        mcpSession: McpSession,
        sessionContext: SessionContext,
        includePromptsFromMcps: Map<String, Set<String>>,
    ): ConversationMessageDocument {
        logger.i {
            "GenieX agent input: ${
                if (get<CoreConfigFlow>().value.obfuscateSensitiveLogs) "[${input.length} chars redacted]" else input
            }"
        }

        val engine = engine() ?: throw IllegalStateException("No local agent engine")
        val prepared = localAgentTools(localModelSchemaCheckpoint.tools, tools)
        val messages = buildList {
            history.forEach { message ->
                val content = message.content ?: return@forEach
                add(LmMessage(role = message.role.chatRole, content = content))
            }
            if (isEmpty()) add(LmMessage(role = "user", content = input))
        }

        val completion = engine.complete(
            modelId = lmConfig.modelId,
            messages = messages,
            toolsJson = prepared.toolsJson,
            maxTokens = MAX_TOKENS,
        )
        val (text, calls) = parseToolCalls(completion.text, prepared.parentMap)

        return ConversationMessageDocument(
            role = MessageRole.assistant,
            content = text.ifBlank { null },
            tool_calls = calls.mapIndexed { index, (name, args) ->
                ToolCall(
                    id = "$name-$index",
                    type = "function",
                    function = FunctionToolCall(name = name, arguments = args.toString()),
                )
            },
            language_model_used = LANGUAGE_MODEL_PREFIX + (completion.modelUsed ?: "local"),
        )
    }

    // The model already emitted composite "parent.short" names; split them for dispatch.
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
                arguments = arguments,
            )
        }
    }

    override fun declaredTools(tools: List<McpSessionTool>): List<ToolDeclarationRecord> =
        localModelSchemaCheckpoint.tools.offeredBy(tools)
            .map { ToolDeclarationRecord(it.servlet, it.toToolDefinition()) }

    /**
     * Splits tool-call markup out of the model text. Supports Qwen/Hermes-style
     * `<tool_call>{"name": ..., "arguments": {...}}</tool_call>` blocks and a bare
     * `{"function_calls": [{"name": ..., "arguments": {...}}]}` object.
     */
    private fun parseToolCalls(
        raw: String,
        parentMap: Map<String, String>,
    ): Pair<String, List<Pair<String, JsonObject>>> {
        val calls = mutableListOf<Pair<String, JsonObject>>()

        toolCallRegex.findAll(raw).forEach { match ->
            val obj = runCatching { Json.parseToJsonElement(match.groupValues[1]).jsonObject }
                .getOrNull() ?: return@forEach
            val shortName = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
            val args = obj["arguments"].asArguments()
            calls += fullName(shortName, parentMap) to args
        }

        if (calls.isEmpty()) {
            val obj = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
            obj?.get("function_calls")?.jsonArray?.forEach { element ->
                val call = element.jsonObject
                val shortName = call["name"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val args = call["arguments"].asArguments()
                calls += fullName(shortName, parentMap) to args
            }
        }

        return raw.replace(toolCallRegex, "").trim() to calls
    }

    private fun fullName(shortName: String, parentMap: Map<String, String>): String {
        if ('.' in shortName) return shortName
        val parent = parentMap[shortName] ?: return shortName
        return "$parent.$shortName"
    }

    /** Arguments are an object in most templates, but some models emit a JSON string. */
    private fun kotlinx.serialization.json.JsonElement?.asArguments(): JsonObject = when (this) {
        is JsonObject -> this
        is kotlinx.serialization.json.JsonPrimitive ->
            runCatching { Json.parseToJsonElement(content).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        else -> JsonObject(emptyMap())
    }

    private val MessageRole.chatRole: String
        get() = when (this) {
            MessageRole.user -> "user"
            MessageRole.assistant -> "assistant"
            MessageRole.tool -> "tool"
            else -> name
        }
}
