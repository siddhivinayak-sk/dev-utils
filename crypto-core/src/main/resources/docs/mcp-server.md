# MCP Server

## Purpose
Run an optional local server that exposes crypto operations as Model Context Protocol tools over an SSE transport, so an external client such as a coding agent can invoke them.

## Inputs
- The bind host and port for the server.
- The set of operations to enable or disable in the tool registry.
- Start, Stop, and Restart actions.

## Outputs
- A running server with its SSE endpoint URL.
- A client configuration snippet to copy into a connecting client.
- The active session count and an activity log of requests.

## Steps
1. Open the MCP management window.
2. Set the host and port.
3. Enable the tools you want to expose.
4. Start the server and copy the endpoint URL or config snippet.
5. Monitor sessions and the activity log, and stop the server when done.

## Security warnings
- The server grants callers access to the enabled operations; bind to localhost and expose only the tools you intend.
- The server is off by default; enable it only when a client genuinely needs it.
