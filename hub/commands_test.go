package main

import (
	"context"
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"os"
	"os/exec"
	"strings"
	"testing"
	"time"
)

// withCommands gives the hub a third program, which holds commands.
func (r *rig) withCommands() *rig {
	before := r.h.merges
	other := r.withMerges()
	r.h.commands, r.h.merges = r.h.merges, before
	return other
}

const everything = "merges=1&commands=1"

func TestCommandsReachOnlyPhonesThatKnowThem(t *testing.T) {
	r := newRig(t, true)
	m, c := r.withMerges(), r.withCommands()
	r.put("waiting", "e12 r7") // a program may only speak for its own kind
	r.put("running", "e11")
	m.put("waiting", "m3")
	c.put("waiting", "r5 r4 e99")
	c.put("running", "r2 m1")
	// A phone starts with the last one, so with the oldest command.
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["m3","e12","r5","r4"],"deny_keys":true,"device":"Test computer","running":["r2"]`)
	if got := r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["m3","e12"]`); strings.Contains(got, "r2") {
		t.Fatal(got)
	}
	r.want("GET", "/v1/changes?commands=1", "", 200, `"changes":["e12"]`) // no version knows commands but not merges
	var older, newer news
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none&merges=1", "", 200, `"count":2`)), &older)
	json.Unmarshal([]byte(r.want("GET", "/v1/next?waiting=none&"+everything, "", 200, `"count":4`)), &newer)
	// Another command is no news for a phone that does not know commands.
	r.h.poll = 700 * time.Millisecond
	ctx, stop := context.WithCancel(context.Background())
	defer stop()
	go r.h.watch(ctx, 50*time.Millisecond)
	c.put("waiting", "r6 r5 r4")
	r.want("GET", "/v1/next?merges=1&waiting="+older.Tag, "", 204, "")
	r.want("GET", "/v1/next?"+everything+"&waiting="+newer.Tag, "", 200, `"count":5`)
}

func TestCommandsGoToTheirOwnProgram(t *testing.T) {
	r := newRig(t, true)
	m, c := r.withMerges(), r.withCommands()
	r.want("GET", "/v1/changes/r3", "", 200, `"got":{"change":"r3"},"tool":"read_proposal"`)
	r.want("GET", "/v1/changes/r3/outcome", "", 200, `"got":{"change":"r3"},"tool":"read_outcome"`)
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "r3", 1), 200, `"change":"r3"`)
	if strings.Contains(r.calls()+m.calls(), "r3") || strings.Count(c.calls(), "decide_proposal") != 1 {
		t.Fatal(r.calls(), m.calls(), c.calls())
	}
	before := r.calls() + m.calls() + c.calls()
	for _, path := range []string{"/v1/changes/r0", "/v1/changes/r3/before?offset=0", "/v1/changes/r3/files?offset=0", "/v1/changes/r3/now", "/v1/changes/e12/outcome", "/v1/changes/m3/outcome", "/v1/changes/r3/outcome/x"} {
		r.want("GET", path, "", 404, "")
	}
	r.want("POST", "/v1/changes/r3/outcome", "", 404, "")
	if r.calls()+m.calls()+c.calls() != before {
		t.Fatal("a bad request reached a program")
	}
	r.h.commands = nil
	r.want("GET", "/v1/changes/r3", "", 404, "")
	r.want("GET", "/v1/changes/r3/outcome", "", 404, "")
	r.want("POST", "/v1/decision", strings.Replace(decision, "e12", "r3", 1), 400, "bad decision")
}

func TestAnyProgramCanBeAway(t *testing.T) {
	r := newRig(t, true)
	m, c := r.withMerges(), r.withCommands()
	r.put("waiting", "e12")
	m.put("waiting", "m3")
	c.put("waiting", "r5")
	c.put("mode", "stale")
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["m3","e12"],"deny_keys":true,"device":"Test computer","partial":true`)
	if got := r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":["m3","e12"]`); strings.Contains(got, "partial") {
		t.Fatal(got)
	}
	c.put("mode", "")
	r.put("mode", "stale")
	m.put("mode", "stale")
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["r5"],"deny_keys":true,"device":"Test computer","partial":true`)
	r.want("GET", "/v1/changes?merges=1", "", 502, "")
	r.want("GET", "/v1/next?waiting=none&"+everything, "", 200, `"count":1`)
	r.want("GET", "/v1/next?waiting=none&merges=1", "", 200, `"waiting":"away"`)
	c.put("mode", "stale")
	r.want("GET", "/v1/changes?"+everything, "", 502, "")
}

func TestTheOwnerChoosesTheCommandProgram(t *testing.T) {
	s := &Store{t.TempDir()}
	for text, good := range map[string]bool{
		`{"command":["/bin/a"],"commands":["/bin/b","x"]}`: true, `{"command":["/bin/a"],"commands":[]}`: false,
		`{"command":["/bin/a"],"commands":["b"]}`: false, `{"commands":["/bin/b"]}`: false,
	} {
		os.WriteFile(s.path(commanderFile), []byte(text), 0o600)
		_, merges, commands, _, err := s.desks()
		if (err == nil) != good || merges != nil || good && commands == nil {
			t.Fatal(text, merges, commands, err)
		}
	}
}

// Run it with MC_RUN=/path/to/gc-run. The commands are real, in a made-up folder.
func TestWithRealCommandProgram(t *testing.T) {
	program := os.Getenv("MC_RUN")
	if program == "" {
		t.Skip("MC_RUN is not set")
	}
	dir := t.TempDir()
	key, public := approvalKey(t)
	os.Mkdir(dir+"/garden", 0o700)
	policy, _ := json.Marshal(object{"schema": 1, "device_label": "Home", "approvers": []object{{"name": "one", "key": public}},
		"grants": []object{{"id": "garden", "folder": dir + "/garden", "place": "Home / garden", "anything": true, "expires_at": time.Now().Add(time.Hour).UTC().Format(time.RFC3339)}}})
	os.WriteFile(dir+"/policy.json", policy, 0o600)
	files := []string{"--policy", dir + "/policy.json", "--receipts", dir + "/receipts.jsonl", "--changes", dir + "/runs"}
	ask := func(script string) string {
		a, _ := json.Marshal(object{"grant": "garden", "program": "/usr/bin/bash", "words": []string{"-c", script}, "reason": "A test."})
		out, err := exec.Command(program, append(append([]string{"call"}, files...), "request_command", string(a))...).Output()
		var m struct{ Request string }
		if err != nil || json.Unmarshal(out, &m) != nil || !runName.MatchString(m.Request) {
			t.Fatal(err, string(out))
		}
		return m.Request
	}
	r := newRig(t, true)
	r.h.commands = newCommander(append(append([]string{program, "serve"}, files...), "--as", "approver"))
	t.Cleanup(func() { r.h.commands.run.end() })
	sign := func(change, says, sends string, with *ecdsa.PrivateKey) string {
		var s struct{ Statement string }
		json.Unmarshal([]byte(r.want("GET", "/v1/changes/"+change, "", 200, "GoreeCloud command approval 1")), &s)
		until := time.Now().Add(2 * time.Minute).UTC().Format(time.RFC3339)
		sum := sha256.Sum256([]byte(s.Statement + "decision: " + says + "\nuntil: " + until + "\n"))
		signed, _ := ecdsa.SignASN1(rand.Reader, with, sum[:])
		b, _ := json.Marshal(object{"change": change, "decision": sends, "until": until, "signature": hex.EncodeToString(signed)})
		return string(b)
	}
	until := func(change, state string) {
		t.Helper()
		for i := 0; i < 200; i++ {
			if _, got := r.do("GET", "/v1/changes/"+change+"/outcome", ""); strings.Contains(got, `"state":"`+state+`"`) {
				return
			}
			time.Sleep(100 * time.Millisecond)
		}
		t.Fatal(change, "never became", state)
	}
	first := ask("echo planted; echo x >> count")
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":["`+first+`"]`)
	r.want("GET", "/v1/changes?merges=1", "", 200, `"changes":[]`)
	stranger, _ := approvalKey(t)
	r.want("POST", "/v1/decision", sign(first, "apply", "apply", stranger), 409, "signature")
	r.want("POST", "/v1/decision", sign(first, "discard", "apply", key), 409, "signature") // the carrier turned it round
	good := sign(first, "apply", "apply", key)
	r.want("POST", "/v1/decision", good, 200, `"state":"running"`)
	until(first, "finished")
	r.want("GET", "/v1/changes/"+first+"/outcome", "", 200, `"ending":"planted\n"`)
	r.want("POST", "/v1/decision", good, 409, "not waiting") // used twice
	second := ask("echo x >> count")
	r.want("POST", "/v1/decision", sign(second, "discard", "discard", key), 200, "discarded")
	third := ask("sleep 60")
	r.want("POST", "/v1/decision", sign(third, "apply", "apply", key), 200, `"state":"running"`)
	until(third, "running")
	r.want("GET", "/v1/changes?"+everything, "", 200, `"changes":[],"deny_keys":true,"device":"Test computer","running":["`+third+`"]`)
	r.want("POST", "/v1/decision", sign(third, "discard", "discard", key), 200, `"state":"stopping"`)
	until(third, "stopped")
	if got, _ := os.ReadFile(dir + "/garden/count"); string(got) != "x\n" {
		t.Fatal(string(got))
	}
}
