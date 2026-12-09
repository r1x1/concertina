# Connecting Concertina

Open **Servers** and add your Rex server URL. The default **Phone network / VPN** route uses the phone's network, including a VPN that is already connected. Each server has its own route.

To edit a saved connection, tap the pencil beside its name in **Servers**, or choose **Edit server** from its workspace menu. Tap **Save** to apply your changes. If you change the URL of a connected server, Concertina reconnects using the new address. Offline servers stay offline.

## SSH

Enter `ssh://user@host`, optionally with a port such as `ssh://user@host:2222`. The host needs Rex installed and an SSH server that permits Unix socket forwarding. On Linux and macOS, Concertina uses the remote Rex CLI to find or start the user's Rex server. To use a specific socket, supply its absolute path, for example `ssh://user@host/tmp/rex.sock`.

For key authentication, add an OpenSSH or PEM private key in **Preferences → SSH keys**, then select that key in the server editor. Supply the passphrase during import if the key is encrypted. Concertina stores the key encrypted with Android Keystore. To erase the stored key, delete it in **SSH keys**.

For Tailscale SSH, leave the key unset. The host's policy must permit keyless authentication for your tailnet identity. If browser approval is required, the app shows the server's SSH sign-in message.

Before trusting the first connection, check the displayed fingerprint against the SSH host. A changed host key prompts for trust again. Removing the last profile for an endpoint clears its key assignment and clipboard permission. Removing the last SSH profile for a host and port clears its trusted fingerprint.

## Built-in Tailscale and Headscale

1. Open **Preferences → Network**. Leave **Control server** blank for Tailscale or enter your Headscale HTTPS URL. Each control server keeps its own sign-in state.
2. Choose the tailnet device name or keep `concertina-android`. Tap **Set up** or **Sign in** and complete sign-in in the browser. If the tailnet requires device approval, approve the phone in the admin console.
3. In the server editor, choose **Built-in Tailscale** and save. Enter a hostname or IP address reachable on that tailnet. Tailnet access rules apply.
4. Open **Preferences → Network** to see the current server route and active peer connections. To return a server to the phone's network, select **Phone network / VPN** in that server's editor.
