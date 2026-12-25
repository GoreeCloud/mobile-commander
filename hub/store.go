package main

import (
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/base32"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"encoding/pem"
	"errors"
	"math/big"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"time"
)

// Store is one owner-only folder: the hub's certificate and the phones the owner approved.
type Store struct{ dir string }

// Phone is one approved phone. Key is the SHA-256 of its public key.
type Phone struct {
	Name  string `json:"name"`
	Key   string `json:"key"`
	Added string `json:"added"`
	// ApprovalKey is the public key, in hexadecimal, with which this phone signs decisions about
	// waiting changes. Empty means that it may not see or decide them.
	ApprovalKey string `json:"approval_key,omitempty"`
}

var phoneName = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,31}$`)

func open(dir string) (*Store, error) {
	info, err := os.Lstat(dir)
	if err != nil {
		return nil, err
	}
	if !info.IsDir() || info.Mode().Perm()&0o077 != 0 {
		return nil, errors.New("the hub folder must be a folder only you can open (chmod 700)")
	}
	return &Store{dir}, nil
}

func (s *Store) path(name string) string { return filepath.Join(s.dir, name) }

// write replaces a file in one step, so a crash never leaves half of it.
func (s *Store) write(name string, data []byte) error {
	f, err := os.CreateTemp(s.dir, ".new-*")
	if err != nil {
		return err
	}
	defer os.Remove(f.Name())
	if _, err = f.Write(data); err == nil {
		err = f.Sync()
	}
	if e := f.Close(); err == nil {
		err = e
	}
	if err != nil {
		return err
	}
	return os.Rename(f.Name(), s.path(name))
}

// create makes the hub's own key and certificate for one address. It never replaces an existing one.
func (s *Store) create(address string) error {
	host, port, err := net.SplitHostPort(address)
	if err != nil || host == "" || port == "" {
		return errors.New("the address must look like 100.64.0.1:8455")
	}
	if _, err := os.Lstat(s.path("hub.pem")); err == nil {
		return errors.New("this folder already has a hub; every phone would have to pair again")
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return err
	}
	serial, err := rand.Int(rand.Reader, new(big.Int).Lsh(big.NewInt(1), 120))
	if err != nil {
		return err
	}
	now := time.Now()
	cert := &x509.Certificate{
		SerialNumber: serial, Subject: pkix.Name{CommonName: "Mobile Commander hub"},
		NotBefore: now.Add(-time.Hour), NotAfter: now.AddDate(3, 0, 0),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
		BasicConstraintsValid: true,
	}
	if ip := net.ParseIP(host); ip != nil {
		cert.IPAddresses = []net.IP{ip}
	} else {
		cert.DNSNames = []string{host}
	}
	der, err := x509.CreateCertificate(rand.Reader, cert, cert, &key.PublicKey, key)
	if err != nil {
		return err
	}
	pkcs8, err := x509.MarshalPKCS8PrivateKey(key)
	if err != nil {
		return err
	}
	if err := s.write("address", []byte(address+"\n")); err != nil {
		return err
	}
	return s.write("hub.pem", append(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}),
		pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: pkcs8})...))
}

func (s *Store) certificate() (tls.Certificate, error) {
	return tls.LoadX509KeyPair(s.path("hub.pem"), s.path("hub.pem"))
}

func (s *Store) address() (string, error) {
	data, err := os.ReadFile(s.path("address"))
	return strings.TrimSpace(string(data)), err
}

// pairingCode holds only public data: where the hub is and the certificate that proves it.
func (s *Store) pairingCode() (string, error) {
	cert, err := s.certificate()
	if err != nil {
		return "", err
	}
	address, err := s.address()
	if err != nil {
		return "", err
	}
	return "mc1|" + address + "|" + base64.RawURLEncoding.EncodeToString(cert.Certificate[0]), nil
}

// phones is read again for every request, so removing a phone works at once.
func (s *Store) phones() ([]Phone, error) {
	data, err := os.ReadFile(s.path("phones.json"))
	if errors.Is(err, os.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	var list []Phone
	if err := json.Unmarshal(data, &list); err != nil {
		return nil, errors.New("phones.json is damaged")
	}
	return list, nil
}

func (s *Store) save(list []Phone) error {
	sort.Slice(list, func(i, j int) bool { return list[i].Name < list[j].Name })
	data, err := json.MarshalIndent(list, "", "  ")
	if err != nil {
		return err
	}
	return s.write("phones.json", append(data, '\n'))
}

func (s *Store) approve(name, key string) error {
	if !phoneName.MatchString(name) {
		return errors.New("use a short name with small letters, digits and hyphens")
	}
	list, err := s.phones()
	if err != nil {
		return err
	}
	for _, p := range list {
		if p.Name == name || p.Key == key {
			return errors.New("that name or phone is already approved; remove it first")
		}
	}
	return s.save(append(list, Phone{Name: name, Key: key, Added: time.Now().UTC().Format(time.RFC3339)}))
}

// approver sets the approval key of an approved phone. An empty key ends that right at once.
func (s *Store) approver(name, key string) error {
	list, err := s.phones()
	if err != nil {
		return err
	}
	for i := range list {
		if list[i].Name == name {
			list[i].ApprovalKey = key
			return s.save(list)
		}
	}
	return errors.New("no phone has that name")
}

func (s *Store) remove(name string) error {
	list, err := s.phones()
	if err != nil {
		return err
	}
	for i, p := range list {
		if p.Name == name {
			return s.save(append(list[:i:i], list[i+1:]...))
		}
	}
	return errors.New("no phone has that name")
}

func keyOf(cert *x509.Certificate) string {
	sum := sha256.Sum256(cert.RawSubjectPublicKeyInfo)
	return hex.EncodeToString(sum[:])
}

// checkCode is the first 125 bits of the key's SHA-256, for a person to compare with the phone.
func checkCode(key string) string {
	raw, err := hex.DecodeString(key)
	if err != nil || len(raw) != sha256.Size {
		return ""
	}
	text := base32.StdEncoding.WithPadding(base32.NoPadding).EncodeToString(raw)[:25]
	return strings.Join([]string{text[:5], text[5:10], text[10:15], text[15:20], text[20:]}, "-")
}
