package coredevices.ring.agent

import coredevices.mcp.client.McpSessionTool
import coredevices.toolschema.LocalModelTool
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Tools JSON plus the short-name -> integration-name map for mapping model calls back. */
data class LocalAgentTools(val toolsJson: String, val parentMap: Map<String, String>)

private val LOCAL_LANGUAGE_MODEL_PREFIXES = listOf("cactus-", "geniex-")

/** Whether `language_model_used` names an on-device agent model (either legacy or GenieX). */
fun String?.isLocalLanguageModel(): Boolean =
    this != null && LOCAL_LANGUAGE_MODEL_PREFIXES.any { startsWith(it) }

/**
 * The local model tool list: the [checkpoint] tools the session currently offers, with their
 * frozen schemas.
 */
internal fun localAgentTools(
    checkpoint: List<LocalModelTool>,
    sessionTools: List<McpSessionTool>,
): LocalAgentTools {
    val tools = checkpoint.offeredBy(sessionTools)
    val toolsJson = buildJsonArray {
        tools.forEach { tool ->
            add(buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("parameters", buildJsonObject {
                        put("type", "object")
                        put("properties", buildJsonObject {
                            tool.parameters.forEach { param ->
                                put(param.name, buildJsonObject {
                                    put("type", param.type)
                                    param.description?.let { put("description", it) }
                                })
                            }
                        })
                        put("required", buildJsonArray {
                            tool.parameters.filter { it.required }.forEach { add(JsonPrimitive(it.name)) }
                        })
                    })
                })
            })
        }
    }.toString()
    return LocalAgentTools(toolsJson, tools.associate { it.name to it.servlet })
}

internal fun List<LocalModelTool>.offeredBy(sessionTools: List<McpSessionTool>): List<LocalModelTool> {
    val offered = sessionTools.map { it.integrationName to it.tool.definition.name }.toSet()
    return filter { (it.servlet to it.name) in offered }
}

internal fun LocalModelTool.toToolDefinition(): Tool = Tool(
    name = name,
    description = description,
    inputSchema = ToolSchema(
        properties = buildJsonObject {
            parameters.forEach { param ->
                put(param.name, buildJsonObject {
                    put("type", param.type)
                    param.description?.let { put("description", it) }
                })
            }
        },
        required = parameters.filter { it.required }.map { it.name },
    ),
)
