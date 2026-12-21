# Connect to Rex

1. Tap **Add server** on the welcome screen. To add another, open **Workspace → ⋮ → Servers** and tap **+**.
2. Enter an [SSH address](#ssh) or the **Server URL** for a direct connection, such as `https://rex.example.com` or `wss://rex.example.com:8443`. For HTTPS and WSS, use the server root without credentials, queries or fragments. The editor accepts HTTP and WS only for `127.0.0.1` and `[::1]`.
3. Choose a **Connection network**. **Phone network / VPN** uses your existing connection. For Concertina’s own tailnet connection, [set up built-in Tailscale](#built-in-tailscale-and-headscale).
   If built-in Tailscale is connected, you can tap a device under **Tailscale devices** instead of typing its address. This fills in `https://` and the device’s tailnet name. Change it to an SSH address if the server isn’t published over HTTPS.
4. Tap **Save & connect**. Open a session in **Workspace** or tap **New session**.

## SSH

Use `ssh://user@host` or `ssh://user@host:2222`. The SSH server must allow Unix socket forwarding. Concertina looks for `rex` on the remote user’s PATH or in `~/.local/bin`. It can start Rex when you connect. To use an existing socket directly, include its absolute path, as in `ssh://user@host/tmp/rex.sock`.

- **Private key.** Under **SSH key**, select a saved key or choose **Import new key** or **Paste new key**. Enter the passphrase if the key is encrypted.
- **Tailscale SSH.** Select **No key (Tailscale SSH)** and follow any sign-in prompt. Your tailnet policy must allow keyless access.

Check the host fingerprint through a separate trusted channel before choosing **Trust host**. If the key changes, verify the new fingerprint before replacing the saved one.

Concertina encrypts each private key using Android Keystore. Removing a server leaves the key available to other servers. Delete it in **Settings → SSH keys** to erase the stored copy and clear its assignments.

## Built-in Tailscale and Headscale

1. Select **Built-in Tailscale** in the server editor and tap **Tailscale settings**, or open **Settings → Network**.
2. Leave **Control server** blank for Tailscale or enter your Headscale HTTPS URL. Each control server has its own sign-in state. The default device name is `concertina-android`.
3. Tap **Set up** or **Sign in** and finish in the browser. Approve the device in the admin console if prompted.
4. Save the server with a URL reachable on that tailnet. To switch back, choose **Phone network / VPN** in the same editor.

The built-in client connects to the control server and network services needed to reach peers. The Android build disables Tailscale log uploads.

## Manage a saved server

In **Workspace → ⋮ → Servers**, tap the pencil beside a server. Changing its URL removes its saved port forwards and cancels active file transfers. When you tap **Save**, connected servers reconnect at the new address. Disconnected servers stay offline.

To disable a server, turn off **Server enabled** and tap **Save**. The server stays in Workspace with a **Disabled** label. Concertina stops connections, background alerts, file transfers and port forwards for that server. Tap its pencil to turn it back on and save. If Concertina was maintaining a connection, it reconnects automatically. Saved port forwards can be restarted manually.

**Remote clipboard** is off by default. To let the active server replace the phone’s clipboard, enable it in **Settings → Network**. Removing a server clears that URL’s clipboard permission and SSH key assignment. Removing the last SSH entry for a host and port also clears its trusted fingerprint.
