//go:build ignore
// +build ignore

// Inert on purpose: this file used to be a copy of dns_android.go, but Go compiles _linux files into Android
// builds too, so the two copies were compiled together and the build failed with "nameservers redeclared". The
// resolver now lives only in dns.go (no GOOS suffix, both builds). Do not add symbols back to this file.
package androiddns
