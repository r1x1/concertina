//go:build !android

package main

// Host tests use the operating system route monitor.
func updateDefaultRoute(name, gateway string) {}
