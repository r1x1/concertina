package main

import (
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"golang.org/x/crypto/ssh"
	"io"
	"net"
	"net/url"
	"os"
	"strings"
	"testing"
	"time"
)

func testSSH(t *testing.T, keyAuth bool) (string, string, string) {
	return testSSHServer(t, keyAuth, nil)
}

func testSSHServer(t *testing.T, keyAuth bool, banner func(ssh.ConnMetadata) string) (string, string, string) {
	t.Helper()
	_, private, _ := ed25519.GenerateKey(rand.Reader)
	host, _ := ssh.NewSignerFromKey(private)
	_, userKey, _ := ed25519.GenerateKey(rand.Reader)
	user, _ := ssh.NewSignerFromKey(userKey)
	config := &ssh.ServerConfig{NoClientAuth: !keyAuth, BannerCallback: banner}
	if keyAuth {
		config.PublicKeyCallback = func(_ ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
			if string(key.Marshal()) != string(user.PublicKey().Marshal()) {
				return nil, fmt.Errorf("key refused")
			}
			return nil, nil
		}
	}
	config.AddHostKey(host)
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go func() {
				server, channels, requests, err := ssh.NewServerConn(conn, config)
				if err != nil {
					conn.Close()
					return
				}
				defer server.Close()
				go ssh.DiscardRequests(requests)
				for channel := range channels {
					switch channel.ChannelType() {
					case "session":
						stream, requests, err := channel.Accept()
						if err != nil {
							continue
						}
						go func() {
							defer stream.Close()
							for request := range requests {
								if request.Type == "exec" {
									request.Reply(true, nil)
									io.WriteString(stream, `{"endpoint":"unix:///tmp/rex%20test.sock"}`)
									stream.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{0}))
									return
								}
								request.Reply(false, nil)
							}
						}()
					case "direct-streamlocal@openssh.com":
						var payload struct {
							Path     string
							Reserved string
							Port     uint32
						}
						ssh.Unmarshal(channel.ExtraData(), &payload)
						if payload.Path != "/tmp/rex test.sock" {
							channel.Reject(ssh.ConnectionFailed, "wrong socket")
							continue
						}
						stream, requests, err := channel.Accept()
						if err != nil {
							continue
						}
						go ssh.DiscardRequests(requests)
						go func() { defer stream.Close(); io.Copy(stream, stream) }()
					default:
						channel.Reject(ssh.UnknownChannelType, "unsupported")
					}
				}
			}()
		}
	}()
	encoded, _ := ssh.MarshalPrivateKey(userKey, "")
	return "ssh://tester@" + listener.Addr().String(), string(pem.EncodeToMemory(encoded)), ssh.FingerprintSHA256(host.PublicKey())
}
func reset(t *testing.T, config configuration) {
	t.Helper()
	config.Directory = t.TempDir()
	if err := configure(config); err != nil {
		t.Fatal(err)
	}
}
func TestSSHTrustAuthenticationAndStream(t *testing.T) {
	for _, keyAuth := range []bool{false, true} {
		t.Run(fmt.Sprint(keyAuth), func(t *testing.T) {
			endpoint, key, fingerprint := testSSH(t, keyAuth)
			u, _ := url.Parse(endpoint)
			reset(t, configuration{})
			defer reset(t, configuration{})
			ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer cancel()
			if _, err := dial(ctx, endpoint, ""); err == nil {
				t.Fatal("unknown host accepted")
			}
			state.Lock()
			prompt := state.prompts[hostIdentity(u)]
			state.Unlock()
			if prompt.ID == 0 || prompt.Fingerprint != fingerprint || prompt.Previous != "" {
				t.Fatalf("missing trust prompt: %+v", prompt)
			}
			if err := dismissHostPrompt(prompt.Host, prompt.Fingerprint, prompt.ID); err != nil {
				t.Fatal(err)
			}
			if _, err := dial(ctx, endpoint, ""); err == nil {
				t.Fatal("dismissed unknown host accepted")
			}
			state.Lock()
			retriedPrompt := state.prompts[hostIdentity(u)]
			state.Unlock()
			if retriedPrompt.ID == 0 || retriedPrompt.ID == prompt.ID || retriedPrompt.Fingerprint != fingerprint {
				t.Fatalf("retry did not create a fresh review prompt: %+v", retriedPrompt)
			}
			config := configuration{Trusted: map[string]string{hostIdentity(u): fingerprint}}
			reset(t, config)
			if keyAuth {
				if _, err := dial(ctx, endpoint, ""); err == nil {
					t.Fatal("missing key accepted")
				}
			} else {
				key = ""
			}
			conn, err := dial(ctx, endpoint, key)
			if err != nil {
				t.Fatal(err)
			}
			defer conn.Close()
			conn.SetDeadline(time.Now().Add(time.Second))
			if _, err = conn.Write([]byte("hello")); err != nil {
				t.Fatal(err)
			}
			buffer := make([]byte, 5)
			if _, err = io.ReadFull(conn, buffer); err != nil || string(buffer) != "hello" {
				t.Fatalf("stream: %q %v", buffer, err)
			}
			config.Routes = map[string]string{"ssh://other@elsewhere": "phone"}
			reset(t, config)
			warm, err := dialWithKey(ctx, endpoint, nil)
			if err != nil {
				t.Fatalf("unrelated route forced reauthentication: %v", err)
			}
			warm.Close()
			state.Lock()
			cached := state.clients[endpoint]
			state.Unlock()
			cached.discovery.Lock()
			if cached.path != "/tmp/rex test.sock" {
				t.Fatal("discovered socket was not cached")
			}
			cached.path = "/stale.sock"
			cached.discovery.Unlock()
			warm, err = dialWithKey(ctx, endpoint, nil)
			if err != nil {
				t.Fatalf("could not rediscover rotated socket: %v", err)
			}
			warm.Close()
			config.Trusted[hostIdentity(u)] = "SHA256:old"
			reset(t, config)
			if _, err = dial(ctx, endpoint, ""); err == nil {
				t.Fatal("changed key accepted")
			}
			state.Lock()
			prompt = state.prompts[hostIdentity(u)]
			state.Unlock()
			if prompt.Previous != "SHA256:old" {
				t.Fatal("changed-key prompt lost previous fingerprint")
			}
		})
	}
}

func TestDismissHostPromptOnlyClearsTheFingerprintTheUserReviewed(t *testing.T) {
	const host = "example.test:22"
	state.Lock()
	state.prompts[host] = hostPrompt{ID: 7, Host: host, Fingerprint: "SHA256:new", Previous: "SHA256:old", Type: "ssh-ed25519"}
	state.Unlock()
	t.Cleanup(func() {
		state.Lock()
		delete(state.prompts, host)
		state.Unlock()
	})

	for _, stale := range []hostPrompt{{Fingerprint: "SHA256:stale", ID: 7}, {Fingerprint: "SHA256:new", ID: 6}} {
		if err := dismissHostPrompt(host, stale.Fingerprint, stale.ID); err == nil {
			t.Fatalf("accepted a stale dismissal: %+v", stale)
		}
		state.Lock()
		current := state.prompts[host]
		state.Unlock()
		if current.ID != 7 || current.Fingerprint != "SHA256:new" {
			t.Fatalf("stale dismissal changed the prompt: %+v", current)
		}
	}
	if err := dismissHostPrompt(host, "SHA256:new", 7); err != nil {
		t.Fatal(err)
	}
	state.Lock()
	_, stillPresent := state.prompts[host]
	state.Unlock()
	if stillPresent {
		t.Fatal("the reviewed host key prompt was not removed")
	}
}
func TestDraftSSHProbeUsesItsOwnRouteAndKeyWithoutChangingSavedState(t *testing.T) {
	endpoint, key, fingerprint := testSSH(t, true)
	u, _ := url.Parse(endpoint)
	identity := hostIdentity(u)
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	reset(t, configuration{})
	defer reset(t, configuration{})
	if _, err := dialProbe(ctx, endpoint, probeOptions{Key: key}); err == nil {
		t.Fatal("draft trusted an unknown host")
	}
	state.Lock()
	prompts := len(state.prompts)
	state.Unlock()
	if prompts != 0 {
		t.Fatal("a draft created a host trust prompt")
	}
	reset(t, configuration{
		Suspended: true,
		Routes:    map[string]string{endpoint: "builtin"},
		Bindings:  map[string]string{endpoint: "saved-key"},
		Trusted:   map[string]string{identity: fingerprint},
	})
	connection, err := dialProbe(ctx, endpoint, probeOptions{Key: key})
	if err != nil {
		t.Fatal(err)
	}
	connection.Close()
	state.Lock()
	defer state.Unlock()
	if !state.config.builtInFor(endpoint) || state.config.Bindings[endpoint] != "saved-key" ||
		state.config.Trusted[identity] != fingerprint || len(state.clients) != 0 {
		t.Fatal("draft changed the saved route, credentials, or cached clients")
	}
}

func TestConfigurationRejectsUnsafeControlURL(t *testing.T) {
	for _, value := range []string{"ftp://host", "https://user:secret@host", "https://host?token=x", "garbage"} {
		if configure(configuration{Directory: t.TempDir(), ControlURL: value}) == nil {
			t.Fatalf("accepted %s", value)
		}
	}
}

// Optional fixture for the Android integration test. Only reaches the disposable socket supplied by the test runner.
func TestAndroidFixture(t *testing.T) {
	path := os.Getenv("CONCERTINA_SSH_FIXTURE_SOCKET")
	if path == "" {
		t.Skip("Android fixture not requested")
	}
	_, private, _ := ed25519.GenerateKey(rand.Reader)
	host, _ := ssh.NewSignerFromKey(private)
	config := &ssh.ServerConfig{NoClientAuth: true}
	config.AddHostKey(host)
	listener, err := net.Listen("tcp", "127.0.0.1:19703")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	data, _ := json.Marshal(map[string]string{"fingerprint": ssh.FingerprintSHA256(host.PublicKey()), "socket": path})
	if err = os.WriteFile("/tmp/concertina-ssh-fixture.json", data, 0600); err != nil {
		t.Fatal(err)
	}
	for {
		conn, err := listener.Accept()
		if err != nil {
			return
		}
		go func() {
			server, channels, requests, err := ssh.NewServerConn(conn, config)
			if err != nil {
				conn.Close()
				return
			}
			defer server.Close()
			go ssh.DiscardRequests(requests)
			for channel := range channels {
				if channel.ChannelType() != "direct-streamlocal@openssh.com" {
					channel.Reject(ssh.UnknownChannelType, "unsupported")
					continue
				}
				var payload struct {
					Path     string
					Reserved string
					Port     uint32
				}
				ssh.Unmarshal(channel.ExtraData(), &payload)
				if payload.Path != path {
					channel.Reject(ssh.ConnectionFailed, "wrong socket")
					continue
				}
				remote, err := net.Dial("unix", path)
				if err != nil {
					channel.Reject(ssh.ConnectionFailed, err.Error())
					continue
				}
				stream, requests, err := channel.Accept()
				if err != nil {
					remote.Close()
					continue
				}
				go ssh.DiscardRequests(requests)
				go func() {
					defer stream.Close()
					defer remote.Close()
					go func() { io.Copy(remote, stream); remote.Close() }()
					io.Copy(stream, remote)
				}()
			}
		}()
	}
}

func TestPerServerNetworkRoutes(t *testing.T) {
	c := configuration{BuiltIn: false, Routes: map[string]string{"https://studio": "builtin", "ssh://me@shipyard": "phone"}}
	if !c.tailscaleEnabled() {
		t.Fatal("a built-in server must enable the tailnet transport")
	}
	if !c.builtInFor("https://studio/") {
		t.Fatal("Rust URL's root slash must match saved server")
	}
	if c.builtInFor("https://other/") {
		t.Fatal("unrelated servers must keep phone routing")
	}
	c.BuiltIn = true
	if c.builtInFor("ssh://me@shipyard") {
		t.Fatal("phone override must bypass global built-in default")
	}
	if !c.builtInFor("https://other") {
		t.Fatal("default must follow global setting")
	}
	c.BuiltIn = false
	c.Routes = nil
	c.Enabled = true
	if !c.tailscaleEnabled() || c.builtInFor("https://other") {
		t.Fatal("preparing sign-in must not change other servers' routes")
	}
}

func TestCancelledEnrollmentKeepsServerRoutesButDoesNotRestartTailscale(t *testing.T) {
	c := configuration{Enabled: true, Suspended: true, Routes: map[string]string{"https://tailnet": "builtin", "https://phone": "phone"}}
	if c.tailscaleEnabled() {
		t.Fatal("cancelled enrollment must not restart from a saved built-in route")
	}
	if !c.builtInFor("https://tailnet/") || c.builtInFor("https://phone/") {
		t.Fatal("cancellation must preserve each server route")
	}
	c.Suspended = false
	if !c.tailscaleEnabled() {
		t.Fatal("explicit setup must be able to resume")
	}
}

func TestImportedSSHKeyIdentityIsStableAcrossPassphrasesAndEncoding(t *testing.T) {
	_, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	signer, _ := ssh.NewSignerFromKey(private)
	plain, _ := ssh.MarshalPrivateKey(private, "")
	encrypted, err := ssh.MarshalPrivateKeyWithPassphrase(private, "", []byte("test-passphrase"))
	if err != nil {
		t.Fatal(err)
	}
	text := string(pem.EncodeToMemory(encrypted))
	a, err := importSSHKey(string(pem.EncodeToMemory(plain)), "")
	if err != nil {
		t.Fatal(err)
	}
	b, err := importSSHKey(text, "test-passphrase")
	if err != nil {
		t.Fatal(err)
	}
	if a["fingerprint"] != ssh.FingerprintSHA256(signer.PublicKey()) || a["fingerprint"] != b["fingerprint"] || b["kind"] != "ssh-ed25519" {
		t.Fatal("imported key identity changed")
	}
	if _, err := ssh.ParsePrivateKey([]byte(b["key"].(string))); err != nil {
		t.Fatal("normalized key still needs its passphrase:", err)
	}
	if _, err := importSSHKey(text, "wrong"); err == nil {
		t.Fatal("wrong passphrase accepted")
	}
	if _, err := importSSHKey("not a key", ""); err == nil {
		t.Fatal("malformed key accepted")
	}
}

func TestTailHostnameDefaultsAndTrims(t *testing.T) {
	if got := tailHostname(configuration{}); got != "concertina-android" {
		t.Fatalf("default hostname = %q", got)
	}
	if got := tailHostname(configuration{Hostname: "  test-phone "}); got != "test-phone" {
		t.Fatalf("custom hostname = %q", got)
	}
}

func TestAndroidInterfaceAddresses(t *testing.T) {
	for _, addresses := range [][]string{nil, {"192.0.2.10/24", "2001:db8::9/64"}} {
		iface := (interfaceInfo{Name: "wlan-test", Index: -1, Addresses: addresses}).netmonInterface()
		got, err := iface.Addrs()
		if err != nil || len(got) != len(addresses) {
			t.Fatalf("interface addresses = %v, %v; want %v", got, err, addresses)
		}
		for i, want := range addresses {
			if got[i].String() != want {
				t.Errorf("address = %s, want %s", got[i], want)
			}
		}
	}
}

func TestStatusLimit(t *testing.T) {
	payload := strings.Repeat("x", 64*1024)
	if got, err := boundedStatus(strings.NewReader(payload)); err != nil || string(got) != payload {
		t.Fatalf("64 KiB response returned %d bytes, err = %v", len(got), err)
	}
	if _, err := boundedStatus(strings.NewReader(payload + "x")); err == nil {
		t.Fatal("accepted oversized response")
	}
}

func TestSharedSSHStreamsSurviveRejectAndUseSeparateBulkTransport(t *testing.T) {
	endpoint, key, fp := testSSH(t, true)
	u, _ := url.Parse(endpoint)
	reset(t, configuration{Trusted: map[string]string{hostIdentity(u): fp}})
	defer reset(t, configuration{})
	ctx, cancel := context.WithTimeout(t.Context(), 4*time.Second)
	defer cancel()
	live, err := dialStream(ctx, endpoint, &key, terminalStream)
	if err != nil {
		t.Fatal(err)
	}
	defer live.Close()
	state.Lock()
	primary := state.clients[endpoint]
	primary.channelRTT = 30 * time.Millisecond
	state.Unlock()
	large, err := dialStream(ctx, endpoint, &key, bulkStream)
	if err != nil {
		t.Fatal(err)
	}
	defer large.Close()
	state.Lock()
	secondary := state.bulk[endpoint]
	state.Unlock()
	if secondary == nil || secondary == primary {
		t.Fatal("large transfer shared the busy terminal transport")
	}
	bad := *u
	bad.Path = "/missing"
	if _, err := openChannel(ctx, primary, &bad); err == nil {
		t.Fatal("invalid socket accepted")
	}
	for _, conn := range []net.Conn{live, large} {
		if _, err := conn.Write([]byte("x")); err != nil {
			t.Fatal(err)
		}
		var echo [1]byte
		if _, err := io.ReadFull(conn, echo[:]); err != nil || echo[0] != 'x' {
			t.Fatalf("echo %v %v", echo, err)
		}
	}
}

func TestCancellingLastSSHWaiterStopsHandshake(t *testing.T) {
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	endpoint, _ := url.Parse("ssh://tester@" + listener.Addr().String())
	ctx, cancel := context.WithCancel(t.Context())
	defer cancel()
	finished := make(chan error, 1)
	go func() { key := ""; _, err := sshClient(ctx, endpoint, &key); finished <- err }()
	c, err := listener.Accept()
	if err != nil {
		t.Fatal(err)
	}
	defer c.Close()
	cancel()
	if err := <-finished; !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
	c.SetReadDeadline(time.Now().Add(time.Second))
	if _, err := io.Copy(io.Discard, c); err != nil {
		t.Fatalf("unwanted login still active: %v", err)
	}
}

func TestSSHKeyLookupDiscardsAChangedBinding(t *testing.T) {
	url, _ := url.Parse("ssh://tester@fixture.test")
	original := configuration{Bindings: map[string]string{url.String(): "previous"}}
	ctx := context.WithValue(t.Context(), dialConfigKey{}, original)
	reset(t, configuration{Bindings: map[string]string{url.String(): "replacement"}})
	defer reset(t, configuration{})
	key := ""
	if _, err := getSSH(ctx, url, &key, false); err == nil || err.Error() != "SSH settings changed" {
		t.Fatalf("resumed an obsolete key lookup: %v", err)
	}
}

func TestBulkSSHFallsBackWhenASecondLoginNeedsApproval(t *testing.T) {
	endpoint, key, fingerprint := testSSHServer(t, true, func(ssh.ConnMetadata) string { return "Approval required" })
	u, _ := url.Parse(endpoint)
	reset(t, configuration{Trusted: map[string]string{hostIdentity(u): fingerprint}})
	defer reset(t, configuration{})
	ctx, cancel := context.WithTimeout(t.Context(), 5*time.Second)
	defer cancel()
	terminal, err := dialStream(ctx, endpoint, &key, terminalStream)
	if err != nil {
		t.Fatal(err)
	}
	defer terminal.Close()
	state.Lock()
	primary := state.clients[endpoint]
	primary.channelRTT = 30 * time.Millisecond
	state.Unlock()
	bulk, err := dialStream(ctx, endpoint, &key, bulkStream)
	if err != nil {
		t.Fatal(err)
	}
	defer bulk.Close()
	if _, err := bulk.Write([]byte("x")); err != nil {
		t.Fatal(err)
	}
	var echo [1]byte
	if _, err := io.ReadFull(bulk, echo[:]); err != nil || echo[0] != 'x' {
		t.Fatalf("fallback echo = %v, %v", echo, err)
	}
	state.Lock()
	defer state.Unlock()
	if state.bulk[endpoint] != nil || state.clients[endpoint] != primary || state.banners[endpoint] != "" || !time.Now().Before(primary.bulkRetry) {
		t.Fatal("supplemental login did not fall back quietly to the live SSH transport")
	}
}

func TestTailStateOmitsSSHPrompts(t *testing.T) {
	reset(t, configuration{})
	for _, field := range []string{"hosts", "banners"} {
		if _, ok := status("tail_state")[field]; ok {
			t.Fatalf("tailnet-only state includes %s", field)
		}
		if _, ok := status("prompts")[field]; !ok {
			t.Fatalf("prompt status is missing %s", field)
		}
	}
}
