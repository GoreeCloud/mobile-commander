package main

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"
)

func phoneCert(t *testing.T) (tls.Certificate, string) {
	t.Helper()
	key, _ := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	c := &x509.Certificate{SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "phone"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour)}
	der, err := x509.CreateCertificate(rand.Reader, c, c, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	leaf, _ := x509.ParseCertificate(der)
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}, keyOf(leaf)
}

func start(t *testing.T) (*Hub, string, *x509.CertPool) {
	t.Helper()
	log.SetOutput(io.Discard)
	dir := t.TempDir()
	os.Chmod(dir, 0o700)
	s, err := open(dir)
	if err != nil {
		t.Fatal(err)
	}
	if err := s.create("127.0.0.1:8455"); err != nil {
		t.Fatal(err)
	}
	h := newHub(s)
	h.poll, h.hand, h.ans = 3*time.Second, 3*time.Second, 2*time.Second
	conf, err := h.tls()
	if err != nil {
		t.Fatal(err)
	}
	srv := httptest.NewUnstartedServer(h)
	srv.TLS = conf
	srv.Config.ErrorLog = log.New(io.Discard, "", 0)
	srv.StartTLS()
	t.Cleanup(srv.Close)
	hub, _ := s.certificate()
	leaf, _ := x509.ParseCertificate(hub.Certificate[0])
	pool := x509.NewCertPool()
	pool.AddCert(leaf)
	return h, srv.URL, pool
}

func client(pool *x509.CertPool, certs ...tls.Certificate) *http.Client {
	return &http.Client{Timeout: 5 * time.Second, Transport: &http.Transport{TLSClientConfig: &tls.Config{RootCAs: pool, Certificates: certs}}}
}

func get(t *testing.T, c *http.Client, url string) (int, map[string]string) {
	t.Helper()
	r, err := c.Get(url + "/v1/next")
	if err != nil {
		t.Fatal(err)
	}
	defer r.Body.Close()
	var q map[string]string
	json.NewDecoder(r.Body).Decode(&q)
	return r.StatusCode, q
}

func post(t *testing.T, c *http.Client, url string, body string) int {
	t.Helper()
	r, err := c.Post(url+"/v1/result", "application/json", strings.NewReader(body))
	if err != nil {
		t.Fatal(err)
	}
	r.Body.Close()
	return r.StatusCode
}

func result(id, status, text string) string {
	b, _ := json.Marshal(map[string]string{"id": id, "status": status, "text": text})
	return string(b)
}

type got struct {
	text string
	err  error
}

func askLater(h *Hub, name, what string) chan got {
	out := make(chan got, 1)
	go func() { t, e := h.ask(context.Background(), name, what); out <- got{t, e} }()
	return out
}

func TestApprovedPhoneAnswersOnce(t *testing.T) {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	if err := h.store.approve("pixel", key); err != nil {
		t.Fatal(err)
	}
	c := client(pool, cert)
	wait := askLater(h, "pixel", "battery")
	code, q := get(t, c, url)
	if code != 200 || q["read"] != "battery" || len(q["id"]) != 32 {
		t.Fatal(code, q)
	}
	if n := post(t, c, url, result(q["id"], "ok", "80%\u202e\x07\nok")); n != 204 {
		t.Fatal(n)
	}
	if g := <-wait; g.err != nil || g.text != "80%\nok" {
		t.Fatalf("%+v", g)
	}
	if n := post(t, c, url, result(q["id"], "ok", "again")); n != 409 {
		t.Fatal("a repeated answer was accepted", n)
	}
	s, _ := h.status()
	if len(s) != 1 || !s[0].Connected {
		t.Fatal(s)
	}
}

func TestUnknownPhoneGetsNothingUntilApproved(t *testing.T) {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	c := client(pool, cert)
	if code, _ := get(t, c, url); code != 403 {
		t.Fatal(code)
	}
	if r := h.obey(context.Background(), order{Do: "allow", Code: "AAAAA-AAAAA-AAAAA-AAAAA-AAAAA", Phone: "pixel"}); r.Error == "" {
		t.Fatal("a wrong code was approved")
	}
	if r := h.obey(context.Background(), order{Do: "allow", Code: checkCode(key), Phone: "pixel"}); r.Error != "" {
		t.Fatal(r.Error)
	}
	began := time.Now()
	if r, err := c.Get(url + "/v1/hello"); err != nil || r.StatusCode != 204 || time.Since(began) > h.poll/2 {
		t.Fatal(r, err)
	}
	if code, _ := get(t, c, url); code != 204 {
		t.Fatal(code)
	}
	if len(h.waiting()) != 0 {
		t.Fatal("approved phone still waits")
	}
}

func TestPhoneWithoutKeyCannotConnect(t *testing.T) {
	_, url, pool := start(t)
	if r, err := client(pool).Get(url + "/v1/next"); err == nil {
		r.Body.Close()
		t.Fatal("connected without a key")
	}
}

func TestPhoneRefusesAnotherHub(t *testing.T) {
	_, url, _ := start(t)
	_, _, other := start(t)
	cert, _ := phoneCert(t)
	if r, err := client(other, cert).Get(url + "/v1/next"); err == nil {
		r.Body.Close()
		t.Fatal("trusted a different hub")
	}
}

func TestRemovedPhoneIsRefusedAtOnceEvenWhileWaiting(t *testing.T) {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	h.store.approve("pixel", key)
	c := client(pool, cert)
	codes := make(chan int, 1)
	go func() { n, _ := get(t, c, url); codes <- n }()
	l := h.link(key)
	for waiting := false; !waiting; time.Sleep(5 * time.Millisecond) {
		h.mu.Lock()
		waiting = l.newer != nil
		h.mu.Unlock()
	}
	if err := h.store.remove("pixel"); err != nil {
		t.Fatal(err)
	}
	select {
	case l.next <- &question{id: "x", key: key, what: "battery", done: make(chan answer, 1)}:
	case <-time.After(5 * time.Second):
		t.Fatal("the phone stopped waiting")
	}
	if n := <-codes; n != 403 {
		t.Fatal("a removed phone received a question", n)
	}
	if code, _ := get(t, c, url); code != 403 {
		t.Fatal(code)
	}
	if _, err := h.ask(context.Background(), "pixel", "battery"); !errors.Is(err, errUnknown) {
		t.Fatal(err)
	}
}

func TestAnotherApprovedPhoneCannotAnswer(t *testing.T) {
	h, url, pool := start(t)
	a, ka := phoneCert(t)
	b, kb := phoneCert(t)
	h.store.approve("one", ka)
	h.store.approve("two", kb)
	wait := askLater(h, "one", "storage")
	_, q := get(t, client(pool, a), url)
	if n := post(t, client(pool, b), url, result(q["id"], "ok", "forged")); n != 409 {
		t.Fatal(n)
	}
	if n := post(t, client(pool, a), url, result(q["id"], "denied", "")); n != 204 {
		t.Fatal(n)
	}
	if g := <-wait; !errors.Is(g.err, errDenied) {
		t.Fatalf("%+v", g)
	}
}

func TestLimitsAndFailures(t *testing.T) {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	h.store.approve("pixel", key)
	c := client(pool, cert)
	if _, err := h.ask(context.Background(), "pixel", "battery"); !errors.Is(err, errOffline) {
		t.Fatal(err)
	}
	if _, err := h.ask(context.Background(), "pixel", "shell"); !errors.Is(err, errWhat) {
		t.Fatal(err)
	}
	wait := askLater(h, "pixel", "device")
	_, q := get(t, c, url)
	if n := post(t, c, url, result(q["id"], "ok", strings.Repeat("a", maxResult))); n != 400 {
		t.Fatal(n)
	}
	if g := <-wait; !errors.Is(g.err, errSilent) {
		t.Fatalf("%+v", g)
	}
	if n := post(t, c, url, result(q["id"], "ok", "late")); n != 409 {
		t.Fatal("a late answer was accepted", n)
	}
	for i := 0; i < maxWaiting+3; i++ {
		stranger, _ := phoneCert(t)
		get(t, client(pool, stranger), url)
	}
	if n := len(h.waiting()); n != maxWaiting {
		t.Fatal(n)
	}
}

func TestFolderAndAddressAreGuarded(t *testing.T) {
	dir := t.TempDir()
	os.Chmod(dir, 0o755)
	if _, err := open(dir); err == nil {
		t.Fatal("a folder others can open was accepted")
	}
	os.Chmod(dir, 0o700)
	s, _ := open(dir)
	if err := s.create("100.64.0.9:8455"); err != nil {
		t.Fatal(err)
	}
	if s.create("100.64.0.9:8455") == nil {
		t.Fatal("an existing hub was replaced")
	}
	if i, _ := os.Stat(s.path("hub.pem")); i.Mode().Perm() != 0o600 {
		t.Fatal(i.Mode())
	}
	code, err := s.pairingCode()
	if err != nil || !strings.HasPrefix(code, "mc1|100.64.0.9:8455|") || strings.Contains(code, "PRIVATE") {
		t.Fatal(code, err)
	}
	for ip, want := range map[string]bool{"100.64.0.9": true, "192.168.1.2": true, "127.0.0.1": true, "0.0.0.0": false, "8.8.8.8": false, "100.128.0.1": false} {
		if private(net.ParseIP(ip)) != want {
			t.Fatal(ip)
		}
	}
	for _, name := range []string{"", "A", "../x", "a b", "-a"} {
		if s.approve(name, "k") == nil {
			t.Fatal(name)
		}
	}
	if s.approve("a", "k") != nil || s.approve("a", "z") == nil || s.approve("b", "k") == nil {
		t.Fatal("duplicate handling")
	}
}

func TestMeshTools(t *testing.T) {
	h, url, pool := start(t)
	local, err := h.listenLocal()
	if err != nil {
		t.Fatal(err)
	}
	defer local.Close()
	go h.serveLocal(local)
	if _, err := h.listenLocal(); err == nil {
		t.Fatal("two hubs share one folder")
	}
	cert, key := phoneCert(t)
	h.store.approve("pixel", key)
	call := func(method, rest string) string {
		var out bytes.Buffer
		meta := `"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientCapabilities":{}}`
		h.store.serveMCP(strings.NewReader(`{"jsonrpc":"2.0","id":1,"method":"`+method+`","params":{`+meta+rest+"}}\n"), &out)
		return out.String()
	}
	if s := call("tools/list", ""); strings.Count(s, `"readOnlyHint":true`) != 2 || strings.Count(s, `"readOnlyHint"`) != 2 {
		t.Fatal(s)
	}
	if s := call("server/discover", ""); !strings.Contains(s, mcpVersion) {
		t.Fatal(s)
	}
	go func() {
		c := client(pool, cert)
		_, q := get(t, c, url)
		post(t, c, url, result(q["id"], "ok", "64% <charging>"))
	}()
	if s := call("tools/call", `,"name":"phone_read","arguments":{"phone":"pixel","read":"battery"}`); !strings.Contains(s, "64% <charging>") || !strings.Contains(s, `"isError":false`) {
		t.Fatal(s)
	}
	if s := call("tools/call", `,"name":"phone_list","arguments":{}`); !strings.Contains(s, "pixel") {
		t.Fatal(s)
	}
	for _, bad := range []string{`,"name":"phone_read","arguments":{"phone":"pixel"}`, `,"name":"phone_read","arguments":{"phone":"pixel","read":"shell"}`, `,"name":"phone_read","arguments":{"phone":"other","read":"battery"}`, `,"name":"phone_read","arguments":{"phone":"pixel","read":"battery","x":1}`} {
		if s := call("tools/call", bad); !strings.Contains(s, `"isError":true`) {
			t.Fatal(s)
		}
	}
	if s := call("tools/call", `,"name":"phone_wipe","arguments":{}`); !strings.Contains(s, "-32602") {
		t.Fatal(s)
	}
	var out bytes.Buffer
	h.store.serveMCP(strings.NewReader("nope\n{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}\n{\"jsonrpc\":\"2.0\",\"method\":\"x\"}\n"), &out)
	if s := out.String(); !strings.Contains(s, "-32700") || !strings.Contains(s, "-32602") || strings.Count(s, "\n") != 2 {
		t.Fatal(s)
	}
}

// The app's RemoteAgentTest expects the same code for the same bytes.
func TestCheckCodeMatchesTheApp(t *testing.T) {
	sum := sha256.Sum256([]byte("phone"))
	if got := checkCode(hex.EncodeToString(sum[:])); got != "IVLJ3-JL7JN-57I4W-XVBSO-6R4BI" {
		t.Fatal(got)
	}
}

func TestNewestCallTakesTheQuestion(t *testing.T) {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	h.store.approve("pixel", key)
	old := make(chan int, 1)
	go func() { n, _ := get(t, client(pool, cert), url); old <- n }()
	time.Sleep(300 * time.Millisecond)
	fresh := make(chan string, 1)
	c := client(pool, cert)
	go func() { _, q := get(t, c, url); fresh <- q["id"] }()
	if n := <-old; n != 204 {
		t.Fatal(n)
	}
	wait := askLater(h, "pixel", "battery")
	post(t, c, url, result(<-fresh, "ok", "50%"))
	if g := <-wait; g.text != "50%" {
		t.Fatalf("%+v", g)
	}
}
