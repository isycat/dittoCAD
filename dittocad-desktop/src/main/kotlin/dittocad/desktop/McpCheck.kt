package dittocad.desktop

import dittocad.ui.Workspace
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import kotlin.system.exitProcess

/**
 * `--mcp-check <file>`: opens [files] in a workspace served over MCP as the window's is, on this runtime, then asks it
 * as a client does, over HTTP: initialize, the tools, and read_document; and checks it listens on loopback alone, its
 * port answering on none of this machine's network addresses. Ends 0 where every answer came and the
 * document was read, 1 with the cause on the error stream where the server could not start (as where the runtime
 * lacks the HTTP server's module) or answered wrong. No window opens.
 */
fun mcpCheck(files: List<String>): Nothing {
    val code = try {
        val opened = openedWorkspace(files)
        val server = McpServer()
        val workspace = Workspace(opened.front, documentFiles = null, mcpHost = server)
        javax.swing.SwingUtilities.invokeAndWait { workspace.mcp.serve(true) }
        val address = checkNotNull(workspace.mcp.address?.takeIf { workspace.mcp.serving }) {
            "the MCP server did not start: ${workspace.mcp.address}"
        }
        val listening = checkNotNull(server.listening)
        check(listening.address.isLoopbackAddress) { "it listens on ${listening.address}, which a network reaches" }
        unreachableFromNetwork(listening.port)
        val initialized = post(address, """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""")
        check("\"serverInfo\"" in initialized) { "initialize answered $initialized" }
        val tools = post(address, """{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        check("\"read_document\"" in tools) { "tools/list has no read_document" }
        val read = post(address, """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"read_document","arguments":{}}}""")
        check("\"isError\":false" in read) { "read_document answered ${read.take(SHOWN)}" }
        javax.swing.SwingUtilities.invokeAndWait { workspace.mcp.serve(false) }
        println("MCP check: served at $address, ${tools.split("\"inputSchema\"").size - 1} tools, the document read")
        0
    } catch (failed: IllegalStateException) {
        System.err.println("MCP check failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: IOException) {
        System.err.println("MCP check failed: ${failed.message ?: failed::class.simpleName}")
        1
    } catch (failed: LinkageError) {
        System.err.println("MCP check failed: ${failed::class.simpleName}: ${failed.message}")
        1
    }
    exitProcess(code)
}

/** Fails where the port answers on any of this machine's network addresses, as another machine would reach it. */
private fun unreachableFromNetwork(port: Int) {
    val outward = java.net.NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        .flatMap { it.inetAddresses().toList() }.filterNot { it.isLoopbackAddress || it.isLinkLocalAddress }
    outward.forEach { address ->
        val reached = runCatching {
            java.net.Socket().use { it.connect(java.net.InetSocketAddress(address, port), REACH_MILLIS) }
        }.isSuccess
        check(!reached) { "the MCP port $port answers on ${address.hostAddress}, a network address" }
    }
}

/** [body] POSTed to [address] as an MCP client sends it; the answer. */
private fun post(address: String, body: String): String {
    val connection = URI(address).toURL().openConnection() as HttpURLConnection
    connection.requestMethod = "POST"
    connection.doOutput = true
    connection.setRequestProperty("Content-Type", "application/json")
    connection.setRequestProperty("Accept", "application/json, text/event-stream")
    connection.outputStream.use { it.write(body.encodeToByteArray()) }
    check(connection.responseCode == HttpURLConnection.HTTP_OK) { "$body answered HTTP ${connection.responseCode}" }
    return connection.inputStream.use { it.readBytes().decodeToString() }
}

// How long a network address is given to answer.
private const val REACH_MILLIS = 1000

// How much of a wrong answer the failure shows.
private const val SHOWN = 400
