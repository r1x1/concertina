package main

import (
	"context"
	"errors"
	"net"
	"net/url"
	"sync"
	"time"
)

type streamPurpose int

const (
	normalStream streamPurpose = iota
	terminalStream
	bulkStream
)

type trackedStream struct {
	net.Conn
	once    sync.Once
	release func()
}

func (s *trackedStream) Close() error {
	var err error
	s.once.Do(func() {
		err = s.Conn.Close()
		s.release()
	})
	return err
}

type sshRoute struct {
	endpoint string
	bulk     bool
}

func (r sshRoute) cache() map[string]*cachedSSH {
	if r.bulk {
		return state.bulk
	}
	return state.clients
}

type sshLogin struct {
	done    chan struct{}
	cancel  context.CancelFunc
	waiters int
	client  *cachedSSH
	err     error
}

// Saved dials can cross an asynchronous Android Keystore lookup. Check the
// original binding and route under the same lock that starts or joins a login.
type dialConfigKey struct{}

func getSSH(ctx context.Context, u *url.URL, key *string, bulk bool) (*cachedSSH, error) {
	if err := ctx.Err(); err != nil {
		return nil, err
	}
	route := sshRoute{u.String(), bulk}
	state.Lock()
	if original, ok := ctx.Value(dialConfigKey{}).(configuration); ok && original.changesEndpoint(state.config, route.endpoint) {
		state.Unlock()
		return nil, errors.New("SSH settings changed")
	}
	if cached := route.cache()[route.endpoint]; cached != nil {
		state.Unlock()
		return cached, nil
	}
	login := state.logins[route]
	if login == nil {
		if key == nil {
			state.Unlock()
			return nil, needSSHKey
		}
		shared, cancel := context.WithTimeout(context.Background(), 25*time.Second)
		login = &sshLogin{done: make(chan struct{}), cancel: cancel}
		state.logins[route] = login
		go finishLogin(shared, route, login, u, *key, state.config)
	}
	login.waiters++
	state.Unlock()
	select {
	case <-login.done:
		return login.client, login.err
	case <-ctx.Done():
		state.Lock()
		login.waiters--
		if login.waiters == 0 && state.logins[route] == login {
			delete(state.logins, route)
			login.cancel()
		}
		state.Unlock()
		return nil, ctx.Err()
	}
}

func finishLogin(ctx context.Context, route sshRoute, login *sshLogin, u *url.URL, key string, config configuration) {
	defer login.cancel()
	client, err := authenticateSSH(ctx, u, key, config, route.bulk)
	state.Lock()
	current := state.logins[route] == login
	if current {
		delete(state.logins, route)
	}
	if err == nil && (!current || ctx.Err() != nil || config.changesEndpoint(state.config, route.endpoint)) {
		err = errors.New("SSH login superseded")
	}
	if err != nil {
		if client != nil {
			client.Close()
		}
		login.err = err
	} else {
		cached := &cachedSSH{Client: client}
		route.cache()[route.endpoint] = cached
		login.client = cached
		if !route.bulk {
			if _, ok := state.banners[route.endpoint]; ok {
				delete(state.banners, route.endpoint)
				promptsChanged()
			}
		} else {
			scheduleBulkClose(route.endpoint, cached)
		}
		go func() {
			client.Wait()
			state.Lock()
			defer state.Unlock()
			if route.cache()[route.endpoint] == cached {
				delete(route.cache(), route.endpoint)
			}
			if cached.idle != nil {
				cached.idle.Stop()
			}
		}()
	}
	close(login.done)
	state.Unlock()
}

// Called under state.Lock. A timer can race its own replacement.
func scheduleBulkClose(endpoint string, client *cachedSSH) {
	if client.users != 0 || state.bulk[endpoint] != client {
		return
	}
	if client.idle != nil {
		client.idle.Stop()
	}
	var timer *time.Timer
	timer = time.AfterFunc(20*time.Second, func() {
		state.Lock()
		if state.bulk[endpoint] != client || client.users != 0 || client.idle != timer {
			state.Unlock()
			return
		}
		delete(state.bulk, endpoint)
		state.Unlock()
		client.Close()
	})
	client.idle = timer
}
