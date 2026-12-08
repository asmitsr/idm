//go:build ignore
// +build ignore

// Inert on purpose: the DNS fallback resolver used to live in this file, but Go compiles _linux files into
// Android builds too, so this file and dns_linux.go were compiled together and the build failed with
// "nameservers redeclared". The resolver now lives only in dns.go (no GOOS suffix, both builds). Do not add
// symbols back to this file.
package androiddns
