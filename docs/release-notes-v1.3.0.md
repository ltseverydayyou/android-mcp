Claude support for Android MCP.

- New **Claude** tab. **Add to Claude Code** registers this phone's MCP server with Claude Code in Termux in one tap. Ready-to-paste Claude Code and Claude Desktop configs are available for computers on the same Wi-Fi.
- **Chats in the app.** Every Claude Code session on the phone appears in the app, including ones started in Termux. Open, search, continue, stop, rename or delete them, or reopen one in Termux with **Open in terminal**. Replies stream live, with a model, a permission mode and phone MCP tool access chosen per message.
- **Model detection.** **Check available models** shows your plan and tests which models your account can use, such as Opus, Sonnet, Haiku and Fable, and which version each resolves to. Unavailable models are greyed out.
- **Quick prompts.** Presets and saved prompts start an in-app chat or open Claude Code in Termux.

The in-app chats use a small helper that the app installs into Termux (`~/.android-mcp/claude_bridge.py`). It listens only on 127.0.0.1 and requires a private token. It needs Claude Code and Python in Termux (`pkg install python`), plus command tools and Termux support turned on in Setup.

Update over v1.2.1 to keep your settings, token, credentials and permissions. The ChatGPT tunnel is unchanged. Install the ARM64 APK on Android 8 or newer.
