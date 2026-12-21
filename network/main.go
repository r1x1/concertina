// Package main provides the app-private Tailscale and SSH byte transports.
package main

/*
#include <stdlib.h>
typedef void (*prompt_callback)(int);
static inline void notify_prompt(prompt_callback callback, int kind) { callback(kind); }
*/
import "C"

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"fmt"
	"io"
	"maps"
	"net"
	"net/url"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"
	"unsafe"

	"golang.org/x/crypto/ssh"
	"golang.org/x/sys/unix"
	"tailscale.com/ipn"
	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

type configuration struct {
	Suspended  bool              `json:"built_in_suspended"`
	Enabled    bool              `json:"built_in_enabled"`
	Routes     map[string]string `json:"routes"`
	BuiltIn    bool              `json:"built_in"`
	ControlURL string            `json:"control_url"`
	Hostname   string            `json:"hostname"`
	Directory  string            `json:"directory"`
	Bindings   map[string]string `json:"bindings"`
	Trusted    map[string]string `json:"trusted"`
}

func (c configuration) tailscaleEnabled() bool {
	if c.Suspended {
		return false
	}
	if c.BuiltIn || c.Enabled {
		return true
	}
	for _, route := range c.Routes {
		if route == "builtin" {
			return true
		}
	}
	return false
}
func (c configuration) builtInFor(endpoint string) bool {
	if u, err := url.Parse(endpoint); err == nil && u.Path == "/" {
		u.Path = ""
		endpoint = u.String()
	}
	switch c.Routes[endpoint] {
	case "builtin":
		return true
	case "phone":
		return false
	}
	return c.BuiltIn
}

type interfaceInfo struct {
	Name      string   `json:"name"`
	Index     int      `json:"index"`
	MTU       int      `json:"mtu"`
	Flags     int      `json:"flags"`
	Addresses []string `json:"addresses"`
}
type androidRoute struct {
	name    string
	gateway string
}

type hostPrompt struct {
	ID          uint64 `json:"id"`
	Host        string `json:"host"`
	Fingerprint string `json:"fingerprint"`
	Previous    string `json:"previous"`
	Type        string `json:"type"`
}

func dismissHostPrompt(host, fingerprint string, id uint64) error {
	if host == "" || fingerprint == "" || id == 0 {
		return errors.New("missing SSH host fingerprint")
	}
	state.Lock()
	defer state.Unlock()
	prompt, ok := state.prompts[host]
	if !ok {
		return nil
	}
	if prompt.Fingerprint != fingerprint || prompt.ID != id {
		return errors.New("the SSH host fingerprint changed; review the current fingerprint")
	}
	delete(state.prompts, host)
	promptsChanged()
	return nil
}

type cachedSSH struct {
	*ssh.Client
	discovery   sync.Mutex
	discovering chan struct{}
	path        string
	interactive int
	channelRTT  time.Duration
	bulkRetry   time.Time
	users       int
	idle        *time.Timer
}

var needSSHKey = errors.New("SSH authentication key lookup required")

var state = struct {
	sync.Mutex
	config       configuration
	interfaces   []interfaceInfo
	defaultRoute androidRoute
	prompts      map[string]hostPrompt
	banners      map[string]string
	bulk         map[string]*cachedSSH
	logins       map[sshRoute]*sshLogin
	clients      map[string]*cachedSSH
	notify       C.prompt_callback

	tailGeneration uint64
	promptID       uint64
}{bulk: make(map[string]*cachedSSH), logins: make(map[sshRoute]*sshLogin), prompts: map[string]hostPrompt{}, banners: map[string]string{}, clients: map[string]*cachedSSH{}}
var tail = struct {
	sync.Mutex
	server    *tsnet.Server
	stopWatch context.CancelFunc
}{}

func init() {
	if runtime.GOOS == "android" {
		// java.net.NetworkInterface uses Android's permitted interface discovery path.
		netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
			state.Lock()
			snapshot := append([]interfaceInfo(nil), state.interfaces...)
			state.Unlock()
			result := make([]netmon.Interface, 0, len(snapshot))
			for _, entry := range snapshot {
				result = append(result, entry.netmonInterface())
			}
			return result, nil
		})
	}
}

func (entry interfaceInfo) netmonInterface() netmon.Interface {
	item := netmon.Interface{
		Interface: &net.Interface{Name: entry.Name, Index: entry.Index, MTU: entry.MTU, Flags: net.Flags(entry.Flags)},
		// A nil slice would ask the Android kernel for addresses again.
		AltAddrs: make([]net.Addr, 0, len(entry.Addresses)),
	}
	for _, address := range entry.Addresses {
		ip, prefix, err := net.ParseCIDR(address)
		if err == nil {
			prefix.IP = ip
			item.AltAddrs = append(item.AltAddrs, prefix)
		}
	}
	return item
}

var configureMutex sync.Mutex

func tailChanged(a, b configuration) bool {
	return a.tailscaleEnabled() != b.tailscaleEnabled() || a.ControlURL != b.ControlURL || a.Directory != b.Directory
}

func (a configuration) changesEndpoint(b configuration, endpoint string) bool {
	u, err := url.Parse(endpoint)
	if err != nil {
		return true
	}
	return a.builtInFor(endpoint) != b.builtInFor(endpoint) || (b.builtInFor(endpoint) && tailChanged(a, b)) ||
		a.Trusted[hostIdentity(u)] != b.Trusted[hostIdentity(u)] || a.Bindings[endpoint] != b.Bindings[endpoint]
}

// Called under state.Lock. The Java callback only schedules a local status read.
func promptsChanged() {
	if state.notify != nil {
		C.notify_prompt(state.notify, 0)
	}
}

//export rexnet_set_prompt_callback
func rexnet_set_prompt_callback(callback C.prompt_callback) {
	state.Lock()
	state.notify = callback
	state.Unlock()
}

func configure(next configuration) error {
	configureMutex.Lock()
	defer configureMutex.Unlock()
	if next.Directory == "" {
		return errors.New("network state directory is missing")
	}
	if next.ControlURL != "" {
		u, err := url.Parse(next.ControlURL)
		if err != nil || u.Scheme != "https" || u.Host == "" || u.User != nil || u.RawQuery != "" || u.Fragment != "" {
			return errors.New("enter a complete control server HTTPS URL")
		}
	}
	if runtime.GOOS == "android" {
		logs := filepath.Join(next.Directory, "logs")
		if err := os.MkdirAll(logs, 0700); err != nil {
			return err
		}
		if err := os.Setenv("TS_LOGS_DIR", logs); err != nil {
			return err
		}
	}
	tail.Lock()
	defer tail.Unlock()
	state.Lock()
	previous := state.config
	state.Unlock()
	if tail.server != nil && !tailChanged(previous, next) && tailHostname(previous) != tailHostname(next) {
		local, err := tail.server.LocalClient()
		if err != nil {
			return err
		}
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		_, err = local.EditPrefs(ctx, &ipn.MaskedPrefs{Prefs: ipn.Prefs{Hostname: tailHostname(next)}, HostnameSet: true})
		cancel()
		if err != nil {
			return err
		}
	}
	state.Lock()
	next.Trusted = maps.Clone(next.Trusted)
	next.Routes = maps.Clone(next.Routes)
	next.Bindings = maps.Clone(next.Bindings)
	if tailChanged(previous, next) {
		state.tailGeneration++
	}
	state.config = next

	var clients []*cachedSSH
	for _, cache := range []map[string]*cachedSSH{state.clients, state.bulk} {
		for endpoint, client := range cache {
			if previous.changesEndpoint(next, endpoint) {
				clients = append(clients, client)
				if client.idle != nil {
					client.idle.Stop()
				}
				delete(cache, endpoint)
			}
		}
	}
	for route, login := range state.logins {
		if previous.changesEndpoint(next, route.endpoint) {
			login.cancel()
			delete(state.logins, route)
		}
	}
	for host := range state.prompts {
		if previous.Trusted[host] != next.Trusted[host] {
			delete(state.prompts, host)
		}
	}
	for endpoint := range state.banners {
		if previous.changesEndpoint(next, endpoint) {
			delete(state.banners, endpoint)
		}
	}
	promptsChanged()
	state.Unlock()
	for _, client := range clients {
		client.Close()
	}
	if tailChanged(previous, next) {
		stopTailWatch()
		old := tail.server
		tail.server = nil
		if old != nil {
			old.Close()
		}
	}
	if next.tailscaleEnabled() && tail.server == nil {
		go func() { _, _ = tailServer() }()
	}
	return nil
}

// tailHostname is the device name the built-in Tailscale node presents, defaulting to concertina-android.
func tailHostname(config configuration) string {
	if name := strings.TrimSpace(config.Hostname); name != "" {
		return name
	}
	return "concertina-android"
}
func tailServer() (*tsnet.Server, error) {
	tail.Lock()
	defer tail.Unlock()
	if tail.server != nil {
		return tail.server, nil
	}
	state.Lock()
	config := state.config
	state.Unlock()
	if !config.tailscaleEnabled() {
		return nil, errors.New("built-in Tailscale is off")
	}
	control := config.ControlURL
	if control == "" {
		control = "https://controlplane.tailscale.com"
	}
	sum := sha256.Sum256([]byte(control))
	// The state directory depends only on the control server, so renaming keeps the node's identity
	// and sign-in; tsnet re-sends the hostname to control on every start.
	server := &tsnet.Server{Dir: filepath.Join(config.Directory, hex.EncodeToString(sum[:16])), Hostname: tailHostname(config), ControlURL: config.ControlURL,
		Logf: func(string, ...any) {}, UserLogf: func(string, ...any) {}}
	if err := server.Start(); err != nil {
		server.Close()
		return nil, err
	}
	tail.server = server
	ctx, cancel := context.WithCancel(context.Background())
	tail.stopWatch = cancel
	go watchTailState(ctx, server)
	return server, nil
}

// Called with the node lock held on replacement or shutdown.
func stopTailWatch() {
	if tail.stopWatch != nil {
		tail.stopWatch()
		tail.stopWatch = nil
	}
}
func watchTailState(ctx context.Context, server *tsnet.Server) {
	local, err := server.LocalClient()
	if err != nil {
		return
	}
	for ctx.Err() == nil {
		watcher, err := local.WatchIPNBus(ctx, ipn.NotifyInitialState)
		if err == nil {
			for {
				event, err := watcher.Next()
				if err != nil {
					break
				}
				if event.State != nil || event.BrowseToURL != nil || event.ErrMessage != nil {
					state.Lock()
					if state.notify != nil {
						C.notify_prompt(state.notify, 1)
					}
					state.Unlock()
				}
			}
			watcher.Close()
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(time.Second):
		}
	}
}
func networkDial(ctx context.Context, endpoint string, address string) (net.Conn, error) {
	state.Lock()
	builtIn := state.config.builtInFor(endpoint)
	state.Unlock()
	return dialNetwork(ctx, builtIn, address)
}

func dialNetwork(ctx context.Context, builtIn bool, address string) (net.Conn, error) {
	if builtIn {
		server, err := tailServer()
		if err != nil {
			return nil, err
		}
		return dialTailnet(ctx, server, address)
	}
	return (&net.Dialer{KeepAlive: 20 * time.Second}).DialContext(ctx, "tcp", address)
}

func dialTailnet(ctx context.Context, server *tsnet.Server, address string) (net.Conn, error) {
	// A returning node has no netmap until control replies. tsnet.Dial
	// handles Starting and NeedsLogin but fails immediately in NoState.
	if v4, v6 := server.TailscaleIPs(); !v4.IsValid() && !v6.IsValid() {
		local, err := server.LocalClient()
		if err != nil {
			return nil, err
		}
		watch, err := local.WatchIPNBus(ctx, ipn.NotifyInitialState)
		if err != nil {
			return nil, err
		}
		defer watch.Close()
		for {
			n, err := watch.Next()
			if err != nil {
				return nil, err
			}
			if n.ErrMessage != nil {
				return nil, errors.New(*n.ErrMessage)
			}
			if n.State != nil && *n.State != ipn.NoState {
				break
			}
		}
	}
	return server.Dial(ctx, "tcp", address)
}

// Cancelling unfinished enrollment must not reset SSH clients or other routes.
func cancelLogin() error {
	tail.Lock()
	defer tail.Unlock()
	server := tail.server
	if server != nil {
		local, err := server.LocalClient()
		if err != nil {
			return err
		}
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		current, err := local.StatusWithoutPeers(ctx)
		if err != nil {
			cancel()
			return err
		}
		if current.BackendState == "Running" {
			cancel()
			return errors.New("Tailscale is already connected; sign-in was not cancelled")
		}
		// The local logout clears the pending interactive login before shutdown.
		err = local.Logout(ctx)
		cancel()
		if err != nil {
			return err
		}
	}
	state.Lock()
	state.config.Suspended = true
	state.Unlock()
	stopTailWatch()
	tail.server = nil
	if server != nil {
		server.Close()
	}
	return nil
}
func hostIdentity(u *url.URL) string {
	port := u.Port()
	if port == "" {
		port = "22"
	}
	return net.JoinHostPort(strings.ToLower(u.Hostname()), port)
}
func sshClient(ctx context.Context, u *url.URL, key *string) (*cachedSSH, error) {
	return getSSH(ctx, u, key, false)
}

func authenticateSSH(ctx context.Context, u *url.URL, key string, config configuration, bulk bool) (*ssh.Client, error) {
	endpoint := u.String()
	identity := hostIdentity(u)
	hostKey := func(_ string, _ net.Addr, key ssh.PublicKey) error {
		fingerprint := ssh.FingerprintSHA256(key)
		state.Lock()
		defer state.Unlock()
		if ctx.Err() != nil || config.changesEndpoint(state.config, endpoint) {
			return errors.New("SSH settings changed")
		}
		trusted := config.Trusted[identity]
		if trusted == fingerprint {
			if _, ok := state.prompts[identity]; ok {
				delete(state.prompts, identity)
				promptsChanged()
			}
			return nil
		}
		if bulk {
			return errors.New("bulk SSH host verification changed")
		}
		prompt := state.prompts[identity]
		if prompt.ID == 0 || prompt.Fingerprint != fingerprint || prompt.Previous != trusted {
			state.promptID++
			prompt.ID = state.promptID
		}
		state.prompts[identity] = hostPrompt{ID: prompt.ID, Host: identity, Fingerprint: fingerprint, Previous: trusted, Type: key.Type()}
		promptsChanged()
		return errors.New("review the SSH host fingerprint in Concertina")
	}
	banner := func(message string) error {
		if bulk {
			return errors.New("use the existing SSH login")
		}
		state.Lock()
		defer state.Unlock()
		if ctx.Err() != nil || config.changesEndpoint(state.config, endpoint) {
			return errors.New("SSH settings changed")
		}
		state.banners[endpoint] = message
		promptsChanged()
		return nil
	}
	return openSSH(ctx, u, key, hostKey, banner, func(ctx context.Context, address string) (net.Conn, error) {
		return dialNetwork(ctx, config.builtInFor(endpoint), address)
	})
}
func openSSH(ctx context.Context, u *url.URL, key string, hostKey ssh.HostKeyCallback, banner ssh.BannerCallback,
	dial func(context.Context, string) (net.Conn, error)) (*ssh.Client, error) {
	user := ""
	if u.User != nil {
		user = u.User.Username()
	}
	if user == "" {
		return nil, errors.New("include the SSH username, such as ssh://alice@host")
	}
	config := &ssh.ClientConfig{User: user, Timeout: 20 * time.Second}
	identity := hostIdentity(u)
	config.HostKeyCallback = hostKey
	config.BannerCallback = banner
	if key != "" {
		signer, err := ssh.ParsePrivateKey([]byte(key))
		if err != nil {
			return nil, errors.New("could not read the saved SSH key")
		}
		config.Auth = []ssh.AuthMethod{ssh.PublicKeys(signer)}
		defer clear(config.Auth) // Release the signer after the handshake.
	}
	connection, err := dial(ctx, identity)
	if err != nil {
		return nil, err
	}
	deadline := time.Now().Add(25 * time.Second)
	if limit, ok := ctx.Deadline(); ok && limit.Before(deadline) {
		deadline = limit
	}
	connection.SetDeadline(deadline)
	stop := context.AfterFunc(ctx, func() { connection.Close() })
	transport, channels, requests, err := ssh.NewClientConn(connection, identity, config)
	if !stop() {
		connection.Close()
		return nil, ctx.Err()
	}
	if err != nil {
		connection.Close()
		return nil, fmt.Errorf("SSH login failed: %w", err)
	}
	connection.SetDeadline(time.Time{})
	return ssh.NewClient(transport, channels, requests), nil
}

const maxStatusBytes = 64 * 1024

func readStatus(session *ssh.Session, command string) ([]byte, error) {
	stdout, err := session.StdoutPipe()
	if err != nil {
		return nil, err
	}
	if err := session.Start(command); err != nil {
		return nil, err
	}
	output, err := boundedStatus(stdout)
	if err != nil {
		return nil, err
	}
	return output, session.Wait()
}

func boundedStatus(reader io.Reader) ([]byte, error) {
	var out bytes.Buffer
	if _, err := io.Copy(&out, io.LimitReader(reader, maxStatusBytes+1)); err != nil {
		return nil, err
	}
	if out.Len() > maxStatusBytes {
		return nil, errors.New("SSH status response exceeds 64 KiB")
	}
	return out.Bytes(), nil
}

func rexSocket(ctx context.Context, client *ssh.Client, u *url.URL, probe bool) (string, error) {
	if u.Path != "" && u.Path != "/" {
		return u.Path, nil
	}
	type opened struct {
		session *ssh.Session
		err     error
	}
	ready := make(chan opened)
	go func() {
		session, err := client.NewSession()
		select {
		case ready <- opened{session, err}:
		case <-ctx.Done():
			if session != nil {
				session.Close()
			}
		}
	}()
	var session *ssh.Session
	var err error
	select {
	case result := <-ready:
		session, err = result.session, result.err
	case <-ctx.Done():
		return "", ctx.Err()
	}
	if err != nil {
		return "", err
	}
	defer session.Close()
	stop := context.AfterFunc(ctx, func() { session.Close() })
	defer stop()
	// Match Rex's CLI discovery. No user text is interpolated into the command.
	const locate = `sh -c 'if command -v rex >/dev/null 2>&1; then r=rex; elif test -x "$HOME/.local/bin/rex"; then r="$HOME/.local/bin/rex"; else echo "Rex is not installed on this SSH host" >&2; exit 127; fi; `
	command := locate + `case "${REX_AUTOSTART-}" in ""|1|t|T|true|TRUE|True) "$r" server start --json;; *) "$r" server status --json;; esac'`
	if probe {
		command = locate + `"$r" --autostart=false server status --json'`
	}
	output, err := readStatus(session, command)
	if err != nil {
		if probe {
			return "", errors.New("Rex is not running on this SSH host")
		}
		return "", errors.New("could not find or start Rex over SSH; install Rex on the host")
	}
	var status struct {
		Endpoint string `json:"endpoint"`
	}
	if json.Unmarshal(output, &status) != nil {
		return "", errors.New("Rex returned an invalid server status")
	}
	remote, err := url.Parse(status.Endpoint)
	if err != nil || remote.Scheme != "unix" || remote.Path == "" {
		return "", errors.New("this SSH host does not expose a Unix-socket Rex server")
	}
	return remote.Path, nil
}
func (c *cachedSSH) socket(ctx context.Context, u *url.URL, stale string) (string, error) {
	if u.Path != "" && u.Path != "/" {
		return u.Path, nil
	}
	for {
		c.discovery.Lock()
		if c.path != "" && c.path != stale {
			path := c.path
			c.discovery.Unlock()
			return path, nil
		}
		pending := c.discovering
		if pending == nil {
			c.discovering = make(chan struct{})
			c.discovery.Unlock()
			path, err := rexSocket(ctx, c.Client, u, false)
			c.discovery.Lock()
			c.path = path
			close(c.discovering)
			c.discovering = nil
			c.discovery.Unlock()
			return path, err
		}
		c.discovery.Unlock()
		select {
		case <-pending:
		case <-ctx.Done():
			return "", ctx.Err()
		}
	}
}

func dial(ctx context.Context, endpoint, key string) (net.Conn, error) {
	return dialWithKey(ctx, endpoint, &key)
}
func dialWithKey(ctx context.Context, endpoint string, key *string) (net.Conn, error) {
	return dialStream(ctx, endpoint, key, normalStream)
}

func dialStream(ctx context.Context, endpoint string, key *string, purpose streamPurpose) (net.Conn, error) {
	u, err := url.Parse(endpoint)
	if err != nil {
		return nil, err
	}
	if u.Scheme != "ssh" {
		return networkDial(ctx, endpoint, serverAddress(u))
	}
	primary, err := sshClient(ctx, u, key)
	if err != nil {
		return nil, err
	}
	state.Lock()
	isolate := purpose == bulkStream && primary.interactive > 0 && time.Now().After(primary.bulkRetry) &&
		(primary.channelRTT >= 15*time.Millisecond || state.bulk[endpoint] != nil)
	state.Unlock()
	if isolate {
		attempt, cancel := context.WithTimeout(ctx, 2*time.Second)
		defer cancel()
		secondary, err := getSSH(attempt, u, key, true)
		if errors.Is(err, needSSHKey) {
			return nil, err
		}
		if err == nil {
			state.Lock()
			valid := state.bulk[endpoint] == secondary
			if valid {
				secondary.users++
				if secondary.idle != nil {
					secondary.idle.Stop()
				}
			}
			state.Unlock()
			if valid {
				conn, err := openChannel(attempt, secondary, u)
				release := func() { state.Lock(); defer state.Unlock(); secondary.users--; scheduleBulkClose(endpoint, secondary) }
				if err == nil {
					return &trackedStream{Conn: conn, release: release}, nil
				}
				release()
			}
		}
		if ctx.Err() != nil {
			return nil, ctx.Err()
		}
		state.Lock()
		primary.bulkRetry = time.Now().Add(time.Minute)
		state.Unlock()
	}
	conn, err := openChannel(ctx, primary, u)
	if err != nil {
		return nil, err
	}
	if purpose != terminalStream {
		return conn, nil
	}
	state.Lock()
	primary.interactive++
	state.Unlock()
	return &trackedStream{Conn: conn, release: func() { state.Lock(); primary.interactive--; state.Unlock() }}, nil
}

func openChannel(ctx context.Context, client *cachedSSH, u *url.URL) (net.Conn, error) {
	path, err := client.socket(ctx, u, "")
	if err != nil {
		return nil, err
	}
	start := time.Now()
	conn, err := client.DialContext(ctx, "unix", path)
	if err == nil {
		state.Lock()
		client.channelRTT = time.Since(start)
		state.Unlock()
		return conn, nil
	}
	var rejected *ssh.OpenChannelError
	if (u.Path == "" || u.Path == "/") && errors.As(err, &rejected) && ctx.Err() == nil {
		path, err = client.socket(ctx, u, path)
		if err == nil {
			return client.DialContext(ctx, "unix", path)
		}
	}
	// The transport's Wait goroutine evicts it on failure. A rejected or
	// cancelled channel can share its transport with a healthy live terminal.
	return nil, err
}

func serverAddress(u *url.URL) string {
	port := u.Port()
	if port == "" {
		if u.Scheme == "https" || u.Scheme == "wss" {
			port = "443"
		} else {
			port = "80"
		}
	}
	return net.JoinHostPort(u.Hostname(), port)
}

type probeOptions struct {
	BuiltIn bool   `json:"builtin"`
	Key     string `json:"key"`
}

type probeSSHConn struct {
	net.Conn
	client *ssh.Client
}

func (c probeSSHConn) Close() error {
	err := c.Conn.Close()
	c.client.Close()
	return err
}

func dialProbe(ctx context.Context, endpoint string, options probeOptions) (net.Conn, error) {
	u, err := url.Parse(endpoint)
	if err != nil {
		return nil, err
	}
	if u.Scheme != "ssh" {
		return dialNetwork(ctx, options.BuiltIn, serverAddress(u))
	}
	identity := hostIdentity(u)
	state.Lock()
	trusted := state.config.Trusted[identity]
	state.Unlock()
	// Only saved host trust is used. A draft never creates a trust prompt or a cached client.
	if trusted == "" {
		return nil, errors.New("verify this SSH host when connecting")
	}
	client, err := openSSH(ctx, u, options.Key, func(_ string, _ net.Addr, key ssh.PublicKey) error {
		if ssh.FingerprintSHA256(key) != trusted {
			return errors.New("verify this SSH host when connecting")
		}
		return nil
	}, nil, func(ctx context.Context, address string) (net.Conn, error) {
		return dialNetwork(ctx, options.BuiltIn, address)
	})
	if err != nil {
		return nil, err
	}
	stop := context.AfterFunc(ctx, func() { client.Close() })
	defer stop()
	path, err := rexSocket(ctx, client, u, true)
	if err == nil {
		conn, dialErr := client.DialContext(ctx, "unix", path)
		if dialErr == nil {
			return probeSSHConn{conn, client}, nil
		}
		err = dialErr
	}
	client.Close()
	return nil, err
}

func status(kind string) map[string]any {
	state.Lock()
	builtIn := state.config.tailscaleEnabled()
	value := map[string]any{"built_in": builtIn}
	if kind != "tail_state" {
		prompts := make([]hostPrompt, 0, len(state.prompts))
		for _, p := range state.prompts {
			prompts = append(prompts, p)
		}
		value["hosts"] = prompts
		value["banners"] = maps.Clone(state.banners)
	}
	state.Unlock()
	if kind != "prompts" && builtIn {
		server, err := tailServer()
		if err != nil {
			value["error"] = err.Error()
			return value
		}
		local, err := server.LocalClient()
		if err != nil {
			value["error"] = err.Error()
			return value
		}
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		defer cancel()
		read := local.StatusWithoutPeers
		if kind == "status" {
			read = local.Status
		}
		current, err := read(ctx)
		if err != nil {
			value["error"] = err.Error()
		} else {
			view := map[string]any{"BackendState": current.BackendState, "AuthURL": current.AuthURL}
			if kind == "status" {
				peers := map[string]any{}
				for id, p := range current.Peer {
					// Devices of people we only share with can't be reached from here.
					if !p.ShareeNode {
						peers[id.String()] = map[string]any{"Active": p.Active, "Online": p.Online, "OS": p.OS, "HostName": p.HostName, "DNSName": p.DNSName, "CurAddr": p.CurAddr, "PeerRelay": p.PeerRelay}
					}
				}
				view["Peer"] = peers
			}
			value["tailscale"] = view
		}
	}
	return value
}

func importSSHKey(text, passphrase string) (map[string]any, error) {
	var key any
	var err error
	if passphrase == "" {
		key, err = ssh.ParseRawPrivateKey([]byte(text))
	} else {
		key, err = ssh.ParseRawPrivateKeyWithPassphrase([]byte(text), []byte(passphrase))
	}
	if err != nil {
		return nil, err
	}
	block, err := ssh.MarshalPrivateKey(key, "")
	if err != nil {
		return nil, err
	}
	signer, err := ssh.NewSignerFromKey(key)
	if err != nil {
		return nil, err
	}
	return map[string]any{"key": string(pem.EncodeToMemory(block)), "fingerprint": ssh.FingerprintSHA256(signer.PublicKey()), "kind": signer.PublicKey().Type()}, nil
}

//export rexnet_command
func rexnet_command(raw *C.char) *C.char {
	var request struct {
		Type             string          `json:"type"`
		Config           configuration   `json:"config"`
		DefaultInterface string          `json:"default_interface"`
		Gateway          string          `json:"gateway"`
		Interfaces       []interfaceInfo `json:"interfaces"`
		Key              string          `json:"key"`
		Passphrase       string          `json:"passphrase"`
		Host             string          `json:"host"`
		Fingerprint      string          `json:"fingerprint"`
		PromptID         uint64          `json:"prompt_id"`
	}
	var result any = map[string]any{}
	err := json.Unmarshal([]byte(C.GoString(raw)), &request)
	if err == nil {
		switch request.Type {
		case "configure":
			err = configure(request.Config)
		case "interfaces":
			state.Lock()
			state.interfaces = request.Interfaces
			route := androidRoute{request.DefaultInterface, request.Gateway}
			changed := state.defaultRoute != route
			state.defaultRoute = route
			updateDefaultRoute(route.name, route.gateway)
			state.Unlock()
			// Android's fallback poll interval is ten minutes. Recheck the
			// snapshot now in case startup saw no usable network.
			tail.Lock()
			if tail.server != nil {
				monitor := tail.server.Sys().NetMon.Get()
				if changed {
					// A gateway-only handoff can leave the interface snapshots identical.
					monitor.InjectEvent()
				} else {
					monitor.Poll()
				}
			}
			tail.Unlock()
		case "status", "tail_state", "prompts":
			result = status(request.Type)
		case "login":
			var server *tsnet.Server
			server, err = tailServer()
			if err == nil {
				local, e := server.LocalClient()
				err = e
				if err == nil {
					ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
					err = local.StartLoginInteractive(ctx)
					cancel()
				}
			}
		case "cancel_login":
			err = cancelLogin()
		case "dismiss_host":
			err = dismissHostPrompt(request.Host, request.Fingerprint, request.PromptID)
		case "import_key":
			result, err = importSSHKey(request.Key, request.Passphrase)
		default:
			err = errors.New("unknown network command")
		}
	}
	if err != nil {
		result = map[string]any{"error": err.Error()}
	}
	bytes, _ := json.Marshal(result)
	return C.CString(string(bytes))
}

//export rexnet_route
func rexnet_route(raw *C.char) C.ulonglong {
	endpoint := C.GoString(raw)
	state.Lock()
	defer state.Unlock()
	if state.config.builtInFor(endpoint) {
		return C.ulonglong(state.tailGeneration<<2 | 1)
	}
	if state.config.tailscaleEnabled() {
		return 2
	}
	return 0
}

// The owner registers before queuing blocking work. Cancellation can therefore
// win even before a worker starts, including between key lookup and redial.
var dialRequests = struct {
	sync.Mutex
	next    uint64
	pending map[uint64]dialRequest
}{pending: make(map[uint64]dialRequest)}

type dialRequest struct {
	ctx    context.Context
	cancel context.CancelFunc
}

//export rexnet_begin_dial
func rexnet_begin_dial(milliseconds C.int) C.ulonglong {
	state.Lock()
	snapshot := state.config
	state.Unlock()
	ctx, cancel := context.WithTimeout(context.WithValue(context.Background(), dialConfigKey{}, snapshot), time.Duration(milliseconds)*time.Millisecond)
	dialRequests.Lock()
	defer dialRequests.Unlock()
	dialRequests.next++
	dialRequests.pending[dialRequests.next] = dialRequest{ctx, cancel}
	return C.ulonglong(dialRequests.next)
}

//export rexnet_cancel_dial
func rexnet_cancel_dial(id C.ulonglong) {
	dialRequests.Lock()
	item, ok := dialRequests.pending[uint64(id)]
	delete(dialRequests.pending, uint64(id))
	dialRequests.Unlock()
	if ok {
		item.cancel()
	}
}
func dialContext(id C.ulonglong) (context.Context, error) {
	dialRequests.Lock()
	defer dialRequests.Unlock()
	item, ok := dialRequests.pending[uint64(id)]
	if !ok {
		return nil, context.Canceled
	}
	return item.ctx, item.ctx.Err()
}

//export rexnet_dial
func rexnet_dial(id C.ulonglong, raw, key *C.char, purpose C.int, errorOut **C.char) C.int {
	ctx, err := dialContext(id)
	if err != nil {
		return relay(nil, err, errorOut)
	}
	var assigned *string
	if key != nil {
		value := C.GoString(key)
		assigned = &value
	}
	connection, err := dialStream(ctx, C.GoString(raw), assigned, streamPurpose(purpose))
	if errors.Is(err, needSSHKey) {
		return -2
	}
	return relay(connection, err, errorOut)
}

//export rexnet_probe_dial
func rexnet_probe_dial(id C.ulonglong, raw, options *C.char, errorOut **C.char) C.int {
	ctx, err := dialContext(id)
	if err != nil {
		return relay(nil, err, errorOut)
	}
	var draft probeOptions
	if err := json.Unmarshal([]byte(C.GoString(options)), &draft); err != nil {
		return relay(nil, err, errorOut)
	}
	connection, err := dialProbe(ctx, C.GoString(raw), draft)
	return relay(connection, err, errorOut)
}

func relay(connection net.Conn, err error, errorOut **C.char) C.int {
	if err != nil {
		*errorOut = C.CString(err.Error())
		return -1
	}
	pair, err := unix.Socketpair(unix.AF_UNIX, unix.SOCK_STREAM, 0)
	if err != nil {
		connection.Close()
		*errorOut = C.CString(err.Error())
		return -1
	}
	unix.CloseOnExec(pair[0])
	unix.CloseOnExec(pair[1])
	file := os.NewFile(uintptr(pair[1]), "rexnet-relay")
	local, err := net.FileConn(file)
	file.Close()
	if err != nil {
		unix.Close(pair[0])
		connection.Close()
		*errorOut = C.CString(err.Error())
		return -1
	}
	go func() {
		defer local.Close()
		defer connection.Close()
		done := make(chan struct{})
		go func() { io.Copy(connection, local); connection.Close(); close(done) }()
		io.Copy(local, connection)
		local.Close()
		<-done
	}()
	return C.int(pair[0])
}

//export rexnet_free
func rexnet_free(pointer unsafe.Pointer) { C.free(pointer) }
func main()                              {}
