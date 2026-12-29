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
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

// withMerges gives the hub a second program, which holds merges.
func (r *rig) withMerges() *rig {
	exe, _ := os.Executable()
	other := &rig{t: r.t, dir: r.t.TempDir()}
	desk := newCommander([]string{exe, "fake-commander", other.dir})
	desk.limit, r.h.merges = time.Second, desk
	r.t.Cleanup(func() {
		desk.turn <- struct{}{} // a watcher may still be finishing its last look
		if desk.run != nil {
			desk.run.end()
		}
	})
	return other
}

func TestMergesReachOnlyPhonesThatKnowThem(t *testing.T) {
	r := newRig(t, true)
	m := r.withMerges()
	r.put("waiting", "e12 m9") // a program may only speak for its own kind
	m.put("waiting", "m3 e99")
	if got := r.want("GET", "/v1/changes", "", 200, `"changes":["e12"]`); strings.Contains(got, "partial") {
		t.Fatal(got)
	}
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["m3","e12"]`)
	var plain, both news
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none", "", 200, `"count":1`)), &plain)
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none&merges=1", "", 200, `"count":2`)), &both)
	// Another merge is no news for a phone that does not know merges.
	r.h.poll = 700 * time.Millisecond
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	go r.h.watch(ctx, 50*time.Millisecond)
	m.put("waiting", "m4 m3")
	r.want("GET", "/v1/next?waiting="+plain.Tag, "", 204, "")
	r.want("GET", "/v1/next?merges=1&waiting="+both.Tag, "", 200, `"count":3`)
}

func TestEachKindGoesToItsOwnProgram(t *testing.T) {
	r := newRig(t, true)
	m := r.withMerges()
	r.want("GET", "/v1/changes/m3", "", 200, `"got":{"change":"m3"}`)
	r.want("GET", "/v1/changes/m3/files?offset=7", "", 200, `"offset":7,"part":"files"`)
	r.want("GET", "/v1/changes/m3/tests?offset=0", "", 200, `"part":"tests"`)
	r.want("GET", "/v1/changes/m3/now", "", 200, `"part":"now"`)
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "m3", 1), 200, `"change":"m3"`)
	if strings.Contains(r.calls(), "m3") || strings.Count(m.calls(), "decide_proposal") != 1 {
		t.Fatal(r.calls(), m.calls())
	}
	before := r.calls() + m.calls()
	for _, path := range []string{"/v1/changes/m0", "/v1/changes/m3/before?offset=0", "/v1/changes/e12/files?offset=0", "/v1/changes/e12/now", "/v1/changes/m3/all", "/v1/changes/x3"} {
		r.want("GET", path, "", 404, "")
	}
	if r.calls()+m.calls() != before {
		t.Fatal("a bad request reached a program")
	}
	// Without the second program, merges do not exist.
	r.h.merges = nil
	r.want("GET", "/v1/changes/m3", "", 404, "")
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "m3", 1), 400, "bad decision")
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":[]`)
}

func TestOneProgramAwayDoesNotHideTheOther(t *testing.T) {
	r := newRig(t, true)
	m := r.withMerges()
	r.put("waiting", "e12")
	m.put("waiting", "m3")
	m.put("mode", "stale")
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["e12"],"deny_keys":true,"device":"Test computer","partial":true`)
	r.want("GET", "/v1/changes", "", 200, `"changes":["e12"]`)
	m.put("mode", "")
	r.put("mode", "stale")
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["m3"],"deny_keys":true,"device":"Test computer","partial":true`)
	r.want("GET", "/v1/changes", "", 502, "")
	r.want("GET", "/v1/next?waiting=none", "", 200, `"waiting":"away"`)
	m.put("mode", "stale")
	r.want("GET", "/v1/changes?merges=1", "", 502, "")
	r.want("GET", "/v1/next?waiting=none&merges=1", "", 200, `"waiting":"away"`)
}

func TestTheOwnerChoosesTheMergeProgram(t *testing.T) {
	s := &Store{t.TempDir()}
	file := filepath.Join(s.dir, commanderFile)
	for text, good := range map[string]bool{
		`{"command":["/bin/a"]}`: true, `{"command":["/bin/a"],"merges":["/bin/b","x"]}`: true,
		`{"command":["/bin/a"],"merges":[]}`: false, `{"command":["/bin/a"],"merges":["b"]}`: false, `{"merges":["/bin/b"]}`: false,
	} {
		os.WriteFile(file, []byte(text), 0o600)
		files, merges, _, _, err := s.desks()
		if (err == nil) != good || good && (files == nil || (merges != nil) != strings.Contains(text, "merges")) {
			t.Fatal(text, files, merges, err)
		}
	}
}

// madeUpGitHub knows one pull request, number 12, and says what it was asked to do.
func madeUpGitHub(t *testing.T) (string, func() []string, func(string)) {
	var mu sync.Mutex
	var merges []string
	head, merged := strings.Repeat("a", 40), false
	base := strings.Repeat("b", 40)
	made := strings.Repeat("9", 40)
	page := func(r *http.Request, all []object) []object {
		if r.URL.Query().Get("page") != "1" {
			return []object{}
		}
		return all
	}
	mux := http.NewServeMux()
	on := func(path string, f func(*http.Request) any) {
		mux.HandleFunc(path, func(w http.ResponseWriter, r *http.Request) {
			mu.Lock()
			defer mu.Unlock()
			json.NewEncoder(w).Encode(f(r))
		})
	}
	at := "/repos/Example/garden"
	on("GET "+at+"/pulls/12", func(*http.Request) any {
		return object{"state": "open", "draft": false, "merged": merged, "mergeable": true, "title": "Water at night", "merge_commit_sha": made,
			"head": object{"sha": head}, "base": object{"ref": "main", "repo": object{"private": false}}}
	})
	on("GET "+at+"/branches/main", func(*http.Request) any {
		return object{"commit": object{"sha": base}, "protection": object{"required_status_checks": object{"contexts": []string{"build"}}}}
	})
	on("GET "+at+"/rules/branches/main", func(r *http.Request) any { return []object{} })
	on("GET "+at+"/commits/{id}/check-runs", func(r *http.Request) any {
		return object{"check_runs": page(r, []object{{"name": "build", "status": "completed", "conclusion": "success"}})}
	})
	on("GET "+at+"/commits/{id}/status", func(*http.Request) any { return object{"statuses": []object{}} })
	on("GET "+at+"/pulls/12/files", func(r *http.Request) any {
		return page(r, []object{{"filename": "plan.md", "status": "modified", "additions": 1, "deletions": 1, "patch": "@@ -1 +1 @@\n-day\n+night"}})
	})
	on("GET "+at+"/compare/{range}", func(*http.Request) any { return object{"behind_by": 0} })
	on("GET "+at+"/git/commits/{id}", func(*http.Request) any {
		return object{"tree": object{"sha": strings.Repeat("7", 40)}, "parents": []object{{"sha": base}}}
	})
	on("PUT "+at+"/pulls/12/merge", func(r *http.Request) any {
		var body struct{ Sha string }
		json.NewDecoder(r.Body).Decode(&body)
		merges, merged = append(merges, body.Sha), true
		return object{"merged": true, "sha": made}
	})
	server := httptest.NewServer(mux)
	t.Cleanup(server.Close)
	return server.URL, func() []string { mu.Lock(); defer mu.Unlock(); return merges }, func(sha string) { mu.Lock(); defer mu.Unlock(); head = sha }
}

// Run it with MC_MERGE=/path/to/gc-merge. GitHub is made up; everything else is real.
func TestWithRealMergeProgram(t *testing.T) {
	program := os.Getenv("MC_MERGE")
	if program == "" {
		t.Skip("MC_MERGE is not set")
	}
	github, merges, move := madeUpGitHub(t)
	dir := t.TempDir()
	key, public := approvalKey(t)
	os.WriteFile(dir+"/key", []byte("made_up_key_0123456789abcdef"), 0o600)
	policy, _ := json.Marshal(object{"schema": 1, "device_label": "Home", "token_file": dir + "/key", "test_api": github, "approvers": []object{{"name": "one", "key": public}},
		"grants": []object{{"id": "garden", "repository": "Example/garden", "expires_at": time.Now().Add(time.Hour).UTC().Format(time.RFC3339)}}})
	os.WriteFile(dir+"/policy.json", policy, 0o600)
	files := []string{"--policy", dir + "/policy.json", "--receipts", dir + "/receipts.jsonl", "--changes", dir + "/merges"}
	ask := func(head string) string {
		a, _ := json.Marshal(object{"repository": "Example/garden", "pull": 12, "head": head})
		out, err := exec.Command(program, append(append([]string{"call"}, files...), "request_merge", string(a))...).Output()
		var m struct{ Merge string }
		if err != nil || json.Unmarshal(out, &m) != nil || !mergeName.MatchString(m.Merge) {
			t.Fatal(err, string(out))
		}
		return m.Merge
	}
	r := newRig(t, true)
	r.h.merges = newCommander(append(append([]string{program, "serve"}, files...), "--as", "approver"))
	t.Cleanup(func() { r.h.merges.run.end() })
	sign := func(change, says, sends string, with *ecdsa.PrivateKey) string {
		var s struct{ Statement string }
		json.Unmarshal([]byte(r.want("GET", "/v1/changes/"+change, "", 200, "GoreeCloud merge approval 1")), &s)
		until := time.Now().Add(2 * time.Minute).UTC().Format(time.RFC3339)
		sum := sha256.Sum256([]byte(s.Statement + "decision: " + says + "\nuntil: " + until + "\n"))
		signed, _ := ecdsa.SignASN1(rand.Reader, with, sum[:])
		b, _ := json.Marshal(object{"change": change, "decision": sends, "until": until, "signature": hex.EncodeToString(signed)})
		return string(b)
	}
	first := ask(strings.Repeat("a", 40))
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["`+first+`"]`)
	r.want("GET", "/v1/changes", "", 200, `"changes":[]`)
	r.want("GET", "/v1/changes/"+first+"/files?offset=0", "", 200, hex.EncodeToString([]byte("+night")))
	r.want("GET", "/v1/changes/"+first+"/now", "", 200, `"ready":true`)
	stranger, _ := approvalKey(t)
	r.want("POST", "/v1/decision", sign(first, "apply", "apply", stranger), 409, "signature")
	r.want("POST", "/v1/decision", sign(first, "discard", "apply", key), 409, "signature") // the carrier turned it round
	r.want("POST", "/v1/decision", sign(first, "discard", "discard", key), 200, "discarded")
	second := ask(strings.Repeat("a", 40))
	approval := sign(second, "apply", "apply", key)
	move(strings.Repeat("e", 40))
	r.want("GET", "/v1/changes/"+second+"/now", "", 200, `"moved":true`)
	r.want("POST", "/v1/decision", approval, 409, "It changed after you looked")
	if len(merges()) != 0 {
		t.Fatal("something was merged without an approval for it")
	}
	third := ask(strings.Repeat("e", 40))
	good := sign(third, "apply", "apply", key)
	r.want("POST", "/v1/decision", good, 200, `"as_tested":true`)
	r.want("POST", "/v1/decision", good, 409, "not waiting") // used twice
	if got := merges(); len(got) != 1 || got[0] != strings.Repeat("e", 40) {
		t.Fatal(got)
	}
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":[]`)
}
