The ChatGPT Tunnel screen now takes the tunnel ID directly and reuses the saved runtime credential. A fresh install can import a credential file through Connection status. Android Keystore protects the saved copy.

This same-version rebuild bundles OpenAI tunnel-client 0.0.23. Direct connections start independently and the tunnel uses the same authenticated server. Connection status checks readiness and control-plane polls. Setup now includes Clear interface cache. Existing credentials, permissions and settings are retained on update.
