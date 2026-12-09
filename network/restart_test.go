package main

import (
	"context"
	"errors"
	"net"
	"net/http"
	"net/http/httptest"
	"sync/atomic"
	"testing"
	"time"

	"tailscale.com/derp/derpserver"
	"tailscale.com/net/netns"
	"tailscale.com/net/stun/stuntest"
	"tailscale.com/tailcfg"
	"tailscale.com/tsnet"
	"tailscale.com/tstest/integration/testcontrol"
	"tailscale.com/types/key"
	"tailscale.com/types/logger"
	"tailscale.com/types/nettype"
)

func TestTailnetDialAfterRestart(t *testing.T) {
	netns.SetEnabled(false)
	t.Cleanup(func() { netns.SetEnabled(true) })
	relay := derpserver.New(key.NewNode(), logger.Discard)
	defer relay.Close()
	relayHTTP := httptest.NewTLSServer(derpserver.Handler(relay))
	defer relayHTTP.Close()
	stun, stopSTUN := stuntest.ServeWithPacketListener(t, nettype.Std{})
	defer stopSTUN()
	node := &tailcfg.DERPNode{Name: "local", RegionID: 1, HostName: "127.0.0.1",
		IPv4: "127.0.0.1", IPv6: "none", STUNPort: stun.Port, STUNTestIP: "127.0.0.1",
		DERPPort: relayHTTP.Listener.Addr().(*net.TCPAddr).Port, InsecureForTests: true}
	control := &testcontrol.Server{DERPMap: &tailcfg.DERPMap{Regions: map[tailcfg.DERPRegionID]*tailcfg.DERPRegion{
		1: {RegionID: 1, RegionCode: "local", Nodes: []*tailcfg.DERPNode{node}},
	}}}
	var restarting atomic.Bool
	resume := make(chan struct{})
	control.HTTPTestServer = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if restarting.Load() {
			select {
			case <-resume:
			case <-r.Context().Done():
				return
			}
		}
		control.ServeHTTP(w, r)
	}))
	defer control.HTTPTestServer.Close()
	dir := t.TempDir()
	newServer := func() *tsnet.Server {
		return &tsnet.Server{Dir: dir, Hostname: "concertina-test", ControlURL: control.HTTPTestServer.URL, UserLogf: logger.Discard}
	}
	ctx, cancel := context.WithTimeout(t.Context(), 20*time.Second)
	defer cancel()
	first := newServer()
	original, err := first.Up(ctx)
	first.Close()
	if err != nil {
		t.Fatal(err)
	}

	// An APK replacement starts a new process with the previous node's state directory.
	restarting.Store(true)
	server := newServer()
	if err := server.Start(); err != nil {
		t.Fatal(err)
	}
	defer server.Close()
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	defer listener.Close()
	short, stop := context.WithTimeout(ctx, 100*time.Millisecond)
	conn, err := dialTailnet(short, server, listener.Addr().String())
	stop()
	if conn != nil {
		conn.Close()
	}
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Errorf("dial during startup = %v, want deadline exceeded", err)
	}

	unblock := time.AfterFunc(50*time.Millisecond, func() { close(resume) })
	defer unblock.Stop()
	conn, err = dialTailnet(ctx, server, listener.Addr().String())
	if err != nil {
		t.Fatal(err)
	}
	conn.Close()
	local, err := server.LocalClient()
	if err != nil {
		t.Fatal(err)
	}
	current, err := local.StatusWithoutPeers(ctx)
	if err != nil {
		t.Fatal(err)
	}
	if current.Self.PublicKey != original.Self.PublicKey {
		t.Fatal("restart changed the node identity")
	}
}
