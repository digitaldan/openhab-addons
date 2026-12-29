# MCP Client

This add-on connects openHAB to [Model Context Protocol](https://modelcontextprotocol.io) (MCP) servers.
The assistants in chat and voice, such as the ones of the ChatGPT and Gemini bindings, can then use the tools of these servers next to openHAB's own tools.

To let assistants outside of openHAB use openHAB itself, install the [MCP Server](https://www.openhab.org/addons/integrations/mcp/) add-on.

## Installation

Install the **Model Context Protocol (MCP) Client** add-on in openHAB under **Settings → Add-on Store → System Integrations**.
**Settings → MCP Servers** is available in Main UI once the add-on is installed.

## Adding a Server

Only administrators can manage servers.
Open **Settings → MCP Servers** in Main UI, add a server and enter its address, for example `https://mcp.example.org/mcp`.
The server has to support the Streamable HTTP transport.

openHAB can connect to a server in three ways:

- **Without a login**, if the server does not need one.
- **With an access token** that the provider of the server gave you.
- **With an OAuth login.** Select **Log in** and sign in with the provider of the server.

For the OAuth login, the server has to know openHAB as a client.
openHAB uses the first of these that applies:

1. The client id, and the client secret if there is one, that you entered for the server.
1. openHAB's client document on openHAB Cloud, if the server accepts such documents. This needs no openHAB Cloud account, and openHAB Cloud does not get the tokens.
1. A registration that openHAB makes with the server.

## Who Can Use the Tools

The tools of a new server can only be used by administrators, and only while full access for administrators is turned on under **Settings → Assistant Access**.
Turn on **Shared** for a server to let everyone who can use the assistants use its tools.

The text a server sends, such as the descriptions and results of its tools, is passed to the language model.
Only add servers you trust.

- In chat and voice, the user is asked before a tool runs, unless the server marks the tool as read-only. **Always confirm** asks before every call.
- The name of each tool starts with the ID of its server.
- Access tokens and client secrets are only sent to the server or provider they were entered for.

## Settings

| Setting          | Default                            | Advanced | Description                                                                                                                                    |
|------------------|------------------------------------|----------|------------------------------------------------------------------------------------------------------------------------------------------------|
| `clientDocument` | `true`                             | NO       | Use openHAB's client document on openHAB Cloud to log in to servers that accept it. When off, openHAB registers itself with the server instead. |
| `cloudUrl`       | `https://mcp-client.myopenhab.org` | YES      | The address at which openHAB Cloud serves the client document. Change it only if you run your own openHAB Cloud.                                |
