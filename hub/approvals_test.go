package main

import (
	"bufio"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/x509"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// The test binary doubles as Commander for the tests below.
func TestMain(m *testing.M) {
	if len(os.Args) == 3 && os.Args[1] == "fake-commander" {
		fakeCommander(os.Args[2])
		return
	}
	os.Exit(m.Run())
}

func fakeCommander(dir string) {
	in := bufio.NewScanner(os.Stdin)
	for in.Scan() {
		f, _ := os.OpenFile(filepath.Join(dir, "calls"), os.O_APPEND|os.O_CREATE|os.O_WRONLY, 0o600)
		f.Write(append(in.Bytes(), '\n'))
		f.Close()
		var q struct {
			ID     json.RawMessage
			Params struct {
				Name      string
				Arguments map[string]any
			}
		}
		json.Unmarshal(in.Bytes(), &q)
		mode, _ := os.ReadFile(filepath.Join(dir, "mode"))
		say := func(v any, bad bool) {
			text, _ := json.Marshal(v)
			out, _ := json.Marshal(object{"jsonrpc": "2.0", "id": q.ID, "result": object{"isError": bad, "content": []object{{"type": "text", "text": string(text)}}}})
			fmt.Println(string(out))
		}
		switch string(mode) {
		case "die":
			os.Remove(filepath.Join(dir, "mode"))
			os.Exit(1)
		case "silent":
			time.Sleep(time.Hour)
		case "stale":
			fmt.Println(`{"jsonrpc":"2.0","id":1,"result":{"isError":false,"content":[{"type":"text","text":"{}"}]}}`)
			continue
		case "refuse":
			say(object{"error": "denied", "message": "The signature\u202e does not match."}, true)
			continue
		}
		switch q.Params.Name {
		case "list_proposals":
			list := []object{}
			names, _ := os.ReadFile(filepath.Join(dir, "waiting"))
			for _, n := range strings.Fields(string(names)) {
				list = append(list, object{"change": n, "path": "secret plan.txt"})
			}
			running := []object{}
			names, _ = os.ReadFile(filepath.Join(dir, "running"))
			for _, n := range strings.Fields(string(names)) {
				running = append(running, object{"change": n})
			}
			say(object{"device": "Test computer", "proposals": list, "running": running}, false)
		default:
			say(object{"tool": q.Params.Name, "got": q.Params.Arguments}, false)
		}
	}
}

type rig struct {
	t     *testing.T
	h     *Hub
	url   string
	phone *http.Client
	dir   string
	key   string
}

func approvalKey(t *testing.T) (*ecdsa.PrivateKey, string) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	der, _ := x509.MarshalPKIXPublicKey(&key.PublicKey)
	return key, hex.EncodeToString(der)
}

func newRig(t *testing.T, approver bool) *rig {
	h, url, pool := start(t)
	cert, key := phoneCert(t)
	if err := h.store.approve("one", key); err != nil {
		t.Fatal(err)
	}
	exe, _ := os.Executable()
	r := &rig{t: t, h: h, url: url, phone: client(pool, cert), dir: t.TempDir()}
	h.commander = newCommander([]string{exe, "fake-commander", r.dir})
	h.commander.limit = time.Second
	t.Cleanup(func() {
		h.commander.turn <- struct{}{} // a watcher may still be finishing its last look
		if h.commander.run != nil {
			h.commander.run.end()
		}
	})
	_, r.key = approvalKey(t)
	if approver {
		if err := h.store.approver("one", r.key); err != nil {
			t.Fatal(err)
		}
	}
	return r
}

func (r *rig) put(name, text string) { os.WriteFile(filepath.Join(r.dir, name), []byte(text), 0o600) }
func (r *rig) calls() string {
	b, _ := os.ReadFile(filepath.Join(r.dir, "calls"))
	return string(b)
}

func (r *rig) do(method, path, body string) (int, string) {
	r.t.Helper()
	q, _ := http.NewRequest(method, r.url+path, strings.NewReader(body))
	a, err := r.phone.Do(q)
	if err != nil {
		r.t.Fatal(err)
	}
	defer a.Body.Close()
	b, _ := io.ReadAll(a.Body)
	return a.StatusCode, string(b)
}

func (r *rig) want(method, path, body string, code int, part string) string {
	r.t.Helper()
	c, text := r.do(method, path, body)
	if c != code || !strings.Contains(text, part) {
		r.t.Fatalf("%s %s: got %d %q, want %d %q", method, path, c, text, code, part)
	}
	return text
}

var decision = `{"change":"e12","decision":"apply","until":"2026-12-31T00:00:00Z","signature":"` + strings.Repeat("ab", 70) + `"}`

func TestApproverReadsAndDecides(t *testing.T) {
	r := newRig(t, true)
	r.put("waiting", "e12 e7")
	if got := r.want("GET", "/v1/changes", "", 200, `"changes":["e12","e7"]`); strings.Contains(got, "secret") || !strings.Contains(got, "Test computer") {
		t.Fatal(got)
	}
	r.want("GET", "/v1/changes/e12", "", 200, `"got":{"change":"e12"}`)
	r.want("GET", "/v1/changes/e12/after?offset=5", "", 200, `"offset":5,"part":"after"`)
	r.want("POST", "/v1/decision", decision, 200, `"tool":"decide_proposal"`)
	r.put("mode", "refuse")
	r.want("POST", "/v1/decision", decision, 409, `"refused":"The signature does not match."`)
}

func TestADenyKeyIsPassedOnOnlyToTurnDown(t *testing.T) {
	r := newRig(t, true)
	_, quick := approvalKey(t)
	extra := `,"deny_key":"` + quick + `","vouched":"` + strings.Repeat("cd", 70) + `"}`
	down := strings.Replace(strings.TrimSuffix(decision, "}")+extra, "apply", "discard", 1)
	if got := r.want("POST", "/v1/decision", down, 200, `"deny_key":"`+quick+`"`); !strings.Contains(got, `"vouched":"cdcd`) {
		t.Fatal(got)
	}
	if got := r.want("POST", "/v1/decision", decision, 200, "decide_proposal"); strings.Contains(got, "deny_key") {
		t.Fatal(got)
	}
	before := r.calls()
	for _, bad := range []string{
		strings.Replace(down, "discard", "apply", 1), strings.Replace(down, quick, "", 1), strings.Replace(down, quick, quick+"00", 1),
		strings.Replace(down, strings.Repeat("cd", 70), "", 1), strings.Replace(down, "cdcd", "zz", 1),
	} {
		r.want("POST", "/v1/decision", bad, 400, "bad decision")
	}
	if r.calls() != before {
		t.Fatal("a bad decision reached Commander")
	}
	r.want("GET", "/v1/changes", "", 200, `"deny_keys":true`)
}

func TestOnlyApproversSeeChanges(t *testing.T) {
	r := newRig(t, false)
	r.put("waiting", "e12")
	for _, p := range []string{"/v1/changes", "/v1/changes/e12", "/v1/changes/e12/before?offset=0"} {
		r.want("GET", p, "", 403, "may not decide")
	}
	r.want("POST", "/v1/decision", decision, 403, "may not decide")
	if err := r.h.store.approver("one", r.key); err != nil {
		t.Fatal(err)
	}
	r.want("GET", "/v1/changes", "", 200, "e12")
	r.h.store.approver("one", "") // works at once
	r.want("GET", "/v1/changes", "", 403, "")
	before := r.calls()
	r.h.store.remove("one")
	r.want("GET", "/v1/changes", "", 403, "not approved")
	r.want("POST", "/v1/decision", decision, 403, "not approved")
	if r.calls() != before {
		t.Fatal("a refused phone reached Commander")
	}
}

func TestBadRequestsNeverReachCommander(t *testing.T) {
	r := newRig(t, true)
	for _, c := range []struct{ method, path, body string }{
		{"GET", "/v1/changes/e0", ""}, {"GET", "/v1/changes/12", ""}, {"GET", "/v1/changes/e12/diff?offset=0", ""}, {"GET", "/v1/changes/e12/after", ""},
		{"GET", "/v1/changes/e12/after?offset=-1", ""}, {"GET", "/v1/changes/e12/after/x?offset=0", ""}, {"POST", "/v1/changes", "{}"}, {"DELETE", "/v1/changes/e12", ""},
		{"GET", "/v1/decision", ""}, {"POST", "/v1/decision", "x"}, {"POST", "/v1/decision", strings.Replace(decision, "e12", "e12 ", 1)},
		{"POST", "/v1/decision", strings.Replace(decision, "apply", "Apply", 1)}, {"POST", "/v1/decision", strings.Replace(decision, "abab", "zz", 1)},
		{"POST", "/v1/decision", strings.Replace(decision, "00:00Z", "00:00", 1)}, {"POST", "/v1/decision", strings.Replace(decision, "e12", strings.Repeat("e", maxResult), 1)},
	} {
		if code, text := r.do(c.method, c.path, c.body); code != 400 && code != 404 && code != 307 && code != 301 {
			t.Fatal(c, code, text)
		}
	}
	if r.calls() != "" {
		t.Fatal(r.calls())
	}
}

func TestPhoneIsWokenWhenAChangeWaits(t *testing.T) {
	r := newRig(t, true)
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	go r.h.watch(ctx, 50*time.Millisecond)
	next := make(chan string, 1)
	go func() { _, s := r.do("GET", "/v1/next?waiting=none", ""); next <- s }()
	time.Sleep(300 * time.Millisecond)
	r.put("waiting", "e12")
	var n news
	select {
	case s := <-next:
		if json.Unmarshal([]byte(s), &n) != nil || n.Count != 1 || n.Tag == "none" || strings.Contains(s, "secret") {
			t.Fatal(s)
		}
	case <-time.After(3 * time.Second):
		t.Fatal("the phone was not told")
	}
	// A phone that knows the latest waits. One that asks in the older way hears nothing about it.
	r.h.poll = 200 * time.Millisecond
	r.want("GET", "/v1/next?waiting="+n.Tag, "", 204, "")
	r.want("GET", "/v1/next", "", 204, "")
	r.h.store.approver("one", "")
	r.want("GET", "/v1/next?waiting=none", "", 204, "")
}

// Commander keeps a receipt of every look, so the hub looks rarely but still knows at once what the phone did.
func TestThePhonesOwnStepsAreFollowedAtOnce(t *testing.T) {
	r := newRig(t, true)
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	go r.h.watch(ctx, time.Hour)
	time.Sleep(100 * time.Millisecond)
	told := func(known string) (n news) {
		t.Helper()
		code, s := r.do("GET", "/v1/next?waiting="+known, "")
		if code != 200 || json.Unmarshal([]byte(s), &n) != nil {
			t.Fatal("the phone was not told", code, s)
		}
		return
	}
	r.put("waiting", "e12")
	r.want("GET", "/v1/hello", "", 204, "")
	first := told("none")
	r.put("waiting", "e12 e13")
	r.want("GET", "/v1/changes", "", 200, "e13")
	second := told(first.Tag)
	r.put("waiting", "")
	r.want("POST", "/v1/decision", decision, 200, "")
	if last := told(second.Tag); first.Count != 1 || second.Count != 2 || last.Count != 0 {
		t.Fatal(first, second, last)
	}
	// Two phones on the same page would cost two looks, but doing nothing costs none.
	r.h.poll = 300 * time.Millisecond
	before := r.calls()
	r.want("GET", "/v1/next?waiting=none", "", 204, "")
	if r.calls() != before {
		t.Fatal("looked without a reason")
	}
}

func TestQuestionsStillReachAnApprover(t *testing.T) {
	r := newRig(t, true)
	out := askLater(r.h, "one", "battery")
	var q map[string]string
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none", "", 200, `"read":"battery"`)), &q)
	r.want("POST", "/v1/result", result(q["id"], "ok", "80%"), 204, "")
	if g := <-out; g.text != "80%" {
		t.Fatal(g)
	}
}

func TestLinkFailures(t *testing.T) {
	r := newRig(t, true)
	r.want("GET", "/v1/changes", "", 200, "")
	r.put("mode", "die") // the session ends; reading is tried once more in a new one
	r.want("GET", "/v1/changes", "", 200, "")
	r.put("mode", "die")
	before := strings.Count(r.calls(), "decide_proposal")
	r.want("POST", "/v1/decision", decision, 502, "cannot be reached")
	if n := strings.Count(r.calls(), "decide_proposal") - before; n != 1 {
		t.Fatal("a decision was sent", n, "times")
	}
	r.put("mode", "stale")
	r.want("GET", "/v1/changes", "", 502, "")
	r.put("mode", "silent")
	r.want("GET", "/v1/changes", "", 502, "")
	r.put("mode", "")
	r.want("GET", "/v1/changes", "", 200, "")
	r.h.commander = newCommander([]string{"/nonexistent"})
	r.want("GET", "/v1/changes", "", 502, "")
}

func TestApprovalKeyNeedsTheOwner(t *testing.T) {
	r := newRig(t, false)
	for _, bad := range []string{"", "00", r.key + "00", strings.Replace(r.key, p256Start, strings.Repeat("0", len(p256Start)), 1)} {
		r.want("POST", "/v1/approval-key", `{"key":"`+bad+`"}`, 400, "")
	}
	r.want("POST", "/v1/approval-key", `{"key":"`+r.key+`"}`, 200, `"confirmed":false`)
	r.want("GET", "/v1/changes", "", 403, "") // an offer alone gives nothing
	offers := r.h.obey(context.Background(), order{Do: "offers"})
	if len(offers.Codes) != 1 || offers.Codes[0] != "one: "+approvalCode(r.key) {
		t.Fatal(offers)
	}
	if a := r.h.obey(context.Background(), order{Do: "approver", Phone: "one", Code: "AAAAA-AAAAA-AAAAA-AAAAA-AAAAA"}); a.Error == "" {
		t.Fatal("a wrong code was accepted")
	}
	r.want("GET", "/v1/changes", "", 403, "")
	if a := r.h.obey(context.Background(), order{Do: "approver", Phone: "one", Code: approvalCode(r.key)}); a.Error != "" || a.Text != r.key {
		t.Fatal(a)
	}
	r.want("GET", "/v1/changes", "", 200, "")
	r.want("POST", "/v1/approval-key", `{"key":"`+r.key+`"}`, 200, `"confirmed":true`)
	// Another key is only an offer again, and the confirmed one stays.
	_, other := approvalKey(t)
	r.want("POST", "/v1/approval-key", `{"key":"`+other+`"}`, 200, `"confirmed":false`)
	if list, _ := r.h.store.phones(); list[0].ApprovalKey != r.key {
		t.Fatal("an offer replaced the confirmed key")
	}
}

func TestCommanderFileMustBePrivate(t *testing.T) {
	h, _, _ := start(t)
	if c, _, _, _, err := h.store.desks(); c != nil || err != nil {
		t.Fatal(c, err)
	}
	file := h.store.path(commanderFile)
	for text, ok := range map[string]bool{`{"command":["/bin/true","x"]}`: true, `{"command":["true"]}`: false, `{"command":[]}`: false, `x`: false} {
		os.WriteFile(file, []byte(text), 0o600)
		if c, _, _, _, err := h.store.desks(); (err == nil && c != nil) != ok {
			t.Fatal(text, err)
		}
	}
	os.WriteFile(file, []byte(`{"command":["/bin/true"]}`), 0o600)
	os.Chmod(file, 0o644)
	if _, _, _, _, err := h.store.desks(); err == nil {
		t.Fatal("a file that others can read was accepted")
	}
}

// With MC_COMMANDER set to the real gc-commander, a made-up phone signs real decisions.
func TestWithRealCommander(t *testing.T) {
	program := os.Getenv("MC_COMMANDER")
	if program == "" {
		t.Skip("MC_COMMANDER is not set")
	}
	dir, _ := filepath.EvalSymlinks(t.TempDir())
	key, public := approvalKey(t)
	os.MkdirAll(dir+"/shared", 0o700)
	os.WriteFile(dir+"/shared/plan.txt", []byte("one\ntwo\n"), 0o600)
	policy, _ := json.Marshal(object{"schema": 1, "device_label": "Home", "approvers": []object{{"name": "one", "key": public}},
		"grants": []object{{"id": "shared", "root": dir + "/shared", "capabilities": []string{"list", "read", "write"}, "expires_at": time.Now().Add(time.Hour).UTC().Format(time.RFC3339)}}})
	os.WriteFile(dir+"/policy.json", policy, 0o600)
	args := []string{"--policy", dir + "/policy.json", "--receipts", dir + "/receipts.jsonl", "--changes", dir + "/undo"}
	propose := func(old, new string) string {
		data, _ := os.ReadFile(dir + "/shared/plan.txt")
		sum := sha256.Sum256(data)
		a, _ := json.Marshal(object{"grant": "shared", "path": "plan.txt", "sha256": hex.EncodeToString(sum[:]), "edits": []object{{"old": old, "new": new}}})
		out, err := exec.Command(program, append(append([]string{"call"}, args...), "edit_file", string(a))...).Output()
		var c struct{ Change, State string }
		if err != nil || json.Unmarshal(out, &c) != nil || c.State != "proposed" {
			t.Fatal(err, string(out))
		}
		return c.Change
	}
	r := newRig(t, true)
	r.h.commander = newCommander(append(append([]string{program, "serve"}, args...), "--as", "approver"))
	statement := func(change string) string {
		var s struct{ Statement string }
		json.Unmarshal([]byte(r.want("GET", "/v1/changes/"+change, "", 200, "GoreeCloud Commander approval 1")), &s)
		return s.Statement
	}
	sign := func(change, says, sends string, with *ecdsa.PrivateKey) string {
		until := time.Now().Add(2 * time.Minute).UTC().Format(time.RFC3339)
		sum := sha256.Sum256([]byte(statement(change) + "decision: " + says + "\nuntil: " + until + "\n"))
		s, _ := ecdsa.SignASN1(rand.Reader, with, sum[:])
		b, _ := json.Marshal(object{"change": change, "decision": sends, "until": until, "signature": hex.EncodeToString(s)})
		return string(b)
	}
	file := func() string { b, _ := os.ReadFile(dir + "/shared/plan.txt"); return string(b) }
	first := propose("two", "2")
	r.want("GET", "/v1/changes", "", 200, first)
	r.want("GET", "/v1/changes/"+first+"/after?offset=0", "", 200, hex.EncodeToString([]byte("one\n2\n")))
	stranger, _ := approvalKey(t)
	r.want("POST", "/v1/decision", sign(first, "apply", "apply", stranger), 409, "signature")
	r.want("POST", "/v1/decision", sign(first, "discard", "apply", key), 409, "signature") // the carrier turned it round
	if file() != "one\ntwo\n" {
		t.Fatal("a wrong signature changed the file")
	}
	good := sign(first, "apply", "apply", key)
	r.want("POST", "/v1/decision", good, 200, "applied")
	if file() != "one\n2\n" {
		t.Fatal(file())
	}
	r.want("POST", "/v1/decision", good, 409, "not waiting") // used twice
	second := propose("one", "1")
	r.want("POST", "/v1/decision", sign(second, "discard", "discard", key), 200, "discarded")
	if file() != "one\n2\n" {
		t.Fatal("a change that was turned down happened")
	}
	r.want("GET", "/v1/changes", "", 200, `"changes":[]`)

	// A second key that the approver vouched for turns down, and never approves.
	quick, public2 := approvalKey(t)
	third := propose("one", "1")
	quickly := func(says, sends string, by *ecdsa.PrivateKey) string {
		var d object
		json.Unmarshal([]byte(sign(third, says, sends, quick)), &d)
		sum := sha256.Sum256([]byte("GoreeCloud Commander deny key 1\nkey: " + public2 + "\n"))
		v, _ := ecdsa.SignASN1(rand.Reader, by, sum[:])
		d["deny_key"], d["vouched"] = public2, hex.EncodeToString(v)
		b, _ := json.Marshal(d)
		return string(b)
	}
	r.want("GET", "/v1/changes/"+third, "", 200, `"deny_keys":true`)
	r.want("POST", "/v1/decision", quickly("apply", "apply", key), 400, "bad decision")
	r.want("POST", "/v1/decision", quickly("discard", "discard", stranger), 409, "signature")
	r.want("POST", "/v1/decision", sign(third, "apply", "apply", quick), 409, "signature")
	r.want("POST", "/v1/decision", quickly("discard", "discard", key), 200, "discarded")
	if file() != "one\n2\n" {
		t.Fatal("a change that was turned down happened")
	}
}
