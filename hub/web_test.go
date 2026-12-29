package main

import (
	"context"
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"os/exec"
	"strings"
	"sync"
	"testing"
	"time"
)

// withWeb gives the hub a program that holds changes to a domain or a website.
func (r *rig) withWeb() *rig {
	before := r.h.merges
	other := r.withMerges()
	r.h.web, r.h.merges = r.h.merges, before
	return other
}

const evenWeb = everything + "&web=1"

func TestWebChangesReachOnlyPhonesThatKnowThem(t *testing.T) {
	r := newRig(t, true)
	m, c, w := r.withMerges(), r.withCommands(), r.withWeb()
	r.put("waiting", "e12 w7") // a program may only speak for its own kind
	m.put("waiting", "m3")
	c.put("waiting", "r5")
	c.put("running", "r2")
	w.put("waiting", "w4 w3 m99")
	w.put("running", "r9")
	// A phone starts with the last one. A command lapses, so it comes before everything else.
	if got := r.want("GET", "/v1/changes?"+evenWeb, "", 200, `"changes":["w4","w3","m3","e12","r5"],"deny_keys":true,"device":"Test computer","running":["r2"]`); strings.Contains(got, "partial") {
		t.Fatal(got)
	}
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["m3","e12","r5"]`)
	r.want("GET", "/v1/changes?merges=1&web=1", "", 200, `"changes":["m3","e12"]`) // no version knows these but not commands
	r.want("GET", "/v1/changes?web=1", "", 200, `"changes":["e12"]`)
	var older, newer news
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none&"+everything, "", 200, `"count":3`)), &older)
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none&"+evenWeb, "", 200, `"count":5`)), &newer)
	r.h.poll = 700 * time.Millisecond
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	go r.h.watch(ctx, 50*time.Millisecond)
	w.put("waiting", "w5 w4 w3")
	r.want("GET", "/v1/next?"+everything+"&waiting="+older.Tag, "", 204, "")
	r.want("GET", "/v1/next?"+evenWeb+"&waiting="+newer.Tag, "", 200, `"count":6`)
}

func TestWebChangesGoToTheirOwnProgram(t *testing.T) {
	r := newRig(t, true)
	m, c, w := r.withMerges(), r.withCommands(), r.withWeb()
	r.want("GET", "/v1/changes/w3", "", 200, `"got":{"change":"w3"},"tool":"read_proposal"`)
	r.want("GET", "/v1/changes/w3/now", "", 200, `"part":"now"`)
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "w3", 1), 200, `"change":"w3"`)
	others := func() string { return r.calls() + m.calls() + c.calls() }
	if strings.Contains(others(), "w3") || strings.Count(w.calls(), "decide_proposal") != 1 {
		t.Fatal(others(), w.calls())
	}
	before := others() + w.calls()
	for _, path := range []string{"/v1/changes/w0", "/v1/changes/w3/before?offset=0", "/v1/changes/w3/files?offset=0", "/v1/changes/w3/outcome", "/v1/changes/w3/now/x", "/v1/changes/e12/now", "/v1/changes/r3/now"} {
		r.want("GET", path, "", 404, "")
	}
	if others()+w.calls() != before {
		t.Fatal("a bad request reached a program")
	}
	r.h.web = nil
	r.want("GET", "/v1/changes/w3", "", 404, "")
	r.want("GET", "/v1/changes/w3/now", "", 404, "")
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "w3", 1), 400, "bad decision")
}

func TestTheOthersStillAnswerWithoutTheWebProgram(t *testing.T) {
	r := newRig(t, true)
	w := r.withWeb()
	r.put("waiting", "e12")
	w.put("waiting", "w3")
	w.put("mode", "stale")
	r.want("GET", "/v1/changes?"+evenWeb, "", 200, `"changes":["e12"],"deny_keys":true,"device":"Test computer","partial":true`)
	if got := r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["e12"]`); strings.Contains(got, "partial") {
		t.Fatal(got)
	}
	w.put("mode", "")
	r.put("mode", "stale")
	r.want("GET", "/v1/changes?"+evenWeb, "", 200, `"changes":["w3"],"deny_keys":true,"device":"Test computer","partial":true`)
	r.want("GET", "/v1/changes?"+everything, "", 502, "")
}

func TestTheOwnerChoosesTheWebProgram(t *testing.T) {
	s := &Store{t.TempDir()}
	for text, good := range map[string]bool{
		`{"command":["/bin/a"],"web":["/bin/b","x"]}`: true, `{"command":["/bin/a"],"web":[]}`: false,
		`{"command":["/bin/a"],"web":["b"]}`: false, `{"web":["/bin/b"]}`: false,
	} {
		os.WriteFile(s.path(commanderFile), []byte(text), 0o600)
		_, merges, commands, web, err := s.desks()
		if (err == nil) != good || merges != nil || commands != nil || good && (web == nil || web.limit < 30*time.Second) {
			t.Fatal(text, merges, commands, web, err)
		}
	}
}

// madeUpServices plays Porkbun with one record and Cloudflare Pages with two versions.
func madeUpServices(t *testing.T) (address string, state func() (value, live string), meddle func(string)) {
	var mu sync.Mutex
	value := "192.0.2.10"
	id := func(letter string) string {
		return strings.Repeat(letter, 8) + "-" + strings.Repeat(letter, 4) + "-" + strings.Repeat(letter, 4) + "-" + strings.Repeat(letter, 4) + "-" + strings.Repeat(letter, 12)
	}
	live := "a"
	mux := http.NewServeMux()
	on := func(pattern string, answer func(*http.Request) any) {
		mux.HandleFunc(pattern, func(w http.ResponseWriter, r *http.Request) {
			mu.Lock()
			defer mu.Unlock()
			w.Header().Set("Content-Type", "application/json")
			json.NewEncoder(w).Encode(answer(r))
		})
	}
	on("GET /porkbun/dns/retrieve/example.com", func(*http.Request) any {
		return object{"status": "SUCCESS", "records": []object{{"id": "101", "type": "A", "name": "photos.example.com", "content": value, "ttl": "600", "prio": "0", "notes": ""}}}
	})
	on("GET /porkbun/dns/preflight/example.com", func(*http.Request) any {
		return object{"status": "SUCCESS", "safe": true, "blockers": []string{}, "warnings": []string{}}
	})
	on("POST /porkbun/dns/edit/example.com/101", func(r *http.Request) any {
		var body struct {
			Content string `json:"content"`
			DryRun  bool   `json:"dryRun"`
		}
		json.NewDecoder(r.Body).Decode(&body)
		if !body.DryRun {
			value = body.Content
		}
		return object{"status": "SUCCESS", "wouldSucceed": true}
	})
	const at = "/cloudflare/accounts/0123456789abcdef0123456789abcdef/pages/projects/garden"
	version := func(letter string) object {
		return object{"id": id(letter), "url": "https://" + strings.Repeat(letter, 8) + ".garden.pages.dev", "environment": "production", "created_on": "2026-11-14T23:33:01.4Z",
			"latest_stage":       object{"name": "deploy", "status": "success"},
			"deployment_trigger": object{"metadata": object{"branch": "main", "commit_hash": strings.Repeat(letter, 40), "commit_message": "Version " + letter}}}
	}
	on("GET "+at, func(*http.Request) any {
		return object{"success": true, "result": object{"name": "garden", "domains": []string{"www.example.com"}, "canonical_deployment": version(live)}}
	})
	on("GET "+at+"/deployments", func(*http.Request) any {
		return object{"success": true, "result": []object{version("a"), version("b")}}
	})
	on("GET "+at+"/deployments/{id}", func(r *http.Request) any {
		return object{"success": true, "result": version(r.PathValue("id")[:1])}
	})
	on("POST "+at+"/deployments/{id}/rollback", func(r *http.Request) any {
		live = r.PathValue("id")[:1]
		return object{"success": true, "result": object{}}
	})
	server := httptest.NewServer(mux)
	t.Cleanup(server.Close)
	return server.URL, func() (string, string) { mu.Lock(); defer mu.Unlock(); return value, live }, func(to string) { mu.Lock(); defer mu.Unlock(); value = to }
}

// Run it with MC_WEB=/path/to/gc-web. The services are made up; everything else is real.
func TestWithRealWebProgram(t *testing.T) {
	program := os.Getenv("MC_WEB")
	if program == "" {
		t.Skip("MC_WEB is not set")
	}
	services, state, meddle := madeUpServices(t)
	dir := t.TempDir()
	key, public := approvalKey(t)
	os.WriteFile(dir+"/porkbun", []byte(`{"api_key":"pk1_made_up_0123456789abcdef","secret_api_key":"sk1_made_up_fedcba9876543210"}`), 0o600)
	os.WriteFile(dir+"/cloudflare", []byte(`{"account_id":"0123456789abcdef0123456789abcdef","api_token":"made-up_token.0123456789abcdef"}`), 0o600)
	ends := time.Now().Add(time.Hour).UTC().Format(time.RFC3339)
	policy, _ := json.Marshal(object{"schema": 1, "device_label": "Home", "test_api": services, "approvers": []object{{"name": "one", "key": public}},
		"domains": []object{{"id": "home", "domain": "example.com", "keys_file": dir + "/porkbun", "careful": []string{}, "expires_at": ends}},
		"sites":   []object{{"id": "site", "site": "garden", "keys_file": dir + "/cloudflare", "expires_at": ends}}})
	os.WriteFile(dir+"/policy.json", policy, 0o600)
	files := []string{"--policy", dir + "/policy.json", "--receipts", dir + "/receipts.jsonl", "--changes", dir + "/web"}
	ask := func(tool string, args object) string {
		a, _ := json.Marshal(args)
		out, err := exec.Command(program, append(append([]string{"call"}, files...), tool, string(a))...).Output()
		var m struct{ Request string }
		if err != nil || json.Unmarshal(out, &m) != nil || !webName.MatchString(m.Request) {
			t.Fatal(err, string(out))
		}
		return m.Request
	}
	move := func(from, to string) string {
		return ask("request_dns_change", object{"domain": "example.com", "action": "change", "type": "A", "name": "photos.example.com", "value": from, "new_value": to})
	}
	r := newRig(t, true)
	r.h.web = newCommander(append(append([]string{program, "serve"}, files...), "--as", "approver"))
	t.Cleanup(func() { r.h.web.run.end() })
	sign := func(change, first, says, sends string, with *ecdsa.PrivateKey) string {
		var s struct{ Statement string }
		json.Unmarshal([]byte(r.want("GET", "/v1/changes/"+change, "", 200, first)), &s)
		until := time.Now().Add(2 * time.Minute).UTC().Format(time.RFC3339)
		sum := sha256.Sum256([]byte(s.Statement + "decision: " + says + "\nuntil: " + until + "\n"))
		signed, _ := ecdsa.SignASN1(rand.Reader, with, sum[:])
		b, _ := json.Marshal(object{"change": change, "decision": sends, "until": until, "signature": hex.EncodeToString(signed)})
		return string(b)
	}
	const dns, site = "GoreeCloud domain approval 1", "GoreeCloud website approval 1"
	first := move("192.0.2.10", "198.51.100.7")
	r.want("GET", "/v1/changes?"+evenWeb, "", 200, `"changes":["`+first+`"]`)
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":[]`)
	r.want("GET", "/v1/changes/"+first+"/now", "", 200, `"ready":true`)
	stranger, _ := approvalKey(t)
	r.want("POST", "/v1/decision", sign(first, dns, "apply", "apply", stranger), 409, "signature")
	r.want("POST", "/v1/decision", sign(first, dns, "discard", "apply", key), 409, "signature") // the carrier turned it round
	r.want("POST", "/v1/decision", sign(first, dns, "discard", "discard", key), 200, "discarded")
	second := move("192.0.2.10", "198.51.100.7")
	approval := sign(second, dns, "apply", "apply", key)
	meddle("192.0.2.99")
	r.want("GET", "/v1/changes/"+second+"/now", "", 200, `"moved":true`)
	r.want("POST", "/v1/decision", approval, 409, "It changed after you looked")
	if value, _ := state(); value != "192.0.2.99" {
		t.Fatal("a record was changed without an approval for it")
	}
	third := move("192.0.2.99", "198.51.100.7")
	good := sign(third, dns, "apply", "apply", key)
	r.want("POST", "/v1/decision", good, 200, `"checked":true`)
	meddle("192.0.2.99")
	r.want("POST", "/v1/decision", good, 409, "not waiting") // used twice
	back := ask("request_site_version", object{"site": "garden", "version": "bbbbbbbb"})
	r.want("GET", "/v1/changes/"+back+"/now", "", 200, `"ready":true`)
	r.want("POST", "/v1/decision", sign(back, site, "apply", "apply", key), 200, `"checked":true`)
	if value, live := state(); value != "192.0.2.99" || live != "b" {
		t.Fatal(value, live)
	}
	r.want("GET", "/v1/changes?"+evenWeb, "", 200, `"changes":[]`)
}
