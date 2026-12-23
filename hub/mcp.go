package main

import (
	"bufio"
	"bytes"
	"encoding/json"
	"io"
	"sort"
)

// The Mesh side: read-only tools over stateless MCP on standard input and output.
const (
	mcpVersion = "2026-07-28"
	mcpMeta    = "io.modelcontextprotocol/"
	maxFrame   = 64 << 10
)

type object = map[string]any

func tools() []object {
	kinds := []string{}
	note := ""
	for k := range reads {
		kinds = append(kinds, k)
	}
	sort.Strings(kinds)
	for _, k := range kinds {
		note += " " + k + ": " + reads[k] + "."
	}
	tool := func(name, text string, fields object, required ...string) object {
		if required == nil {
			required = []string{}
		}
		return object{"name": name, "description": text,
			"inputSchema": object{"type": "object", "properties": fields, "required": required, "additionalProperties": false},
			"annotations": object{"readOnlyHint": true, "openWorldHint": false}}
	}
	return []object{
		tool("phone_list", "List the owner's approved phones and whether each is connected now.", object{}),
		tool("phone_read", "Read one thing from an approved, connected phone. It changes nothing."+note, object{
			"phone": object{"type": "string", "description": "Name from phone_list"},
			"read":  object{"type": "string", "enum": kinds, "description": "What to read"},
		}, "phone", "read"),
	}
}

func (s *Store) callTool(name string, args map[string]json.RawMessage) (string, bool) {
	text := func(key string) (v string) { json.Unmarshal(args[key], &v); return v }
	o := order{Do: "status"}
	switch {
	case name == "phone_list" && len(args) == 0:
	case name == "phone_read" && len(args) == 2 && text("phone") != "" && text("read") != "":
		o = order{Do: "read", Phone: text("phone"), What: text("read")}
	default:
		return "Unexpected arguments.", true
	}
	r, err := s.tell(o)
	if err != nil {
		return err.Error(), true
	}
	if o.Do == "read" {
		return r.Text, false
	}
	if r.Phones == nil {
		r.Phones = []Status{}
	}
	data, _ := json.Marshal(r.Phones)
	return string(data), false
}

func (s *Store) handle(line []byte) object {
	var q struct {
		Version string                     `json:"jsonrpc"`
		ID      json.RawMessage            `json:"id"`
		Method  string                     `json:"method"`
		Params  map[string]json.RawMessage `json:"params"`
	}
	fail := func(code int, text string) object {
		out := object{"jsonrpc": "2.0", "error": object{"code": code, "message": text}}
		if len(q.ID) > 0 {
			out["id"] = q.ID
		}
		return out
	}
	if json.Unmarshal(line, &q) != nil {
		q.ID = nil
		return fail(-32700, "Invalid frame")
	}
	if len(q.ID) == 0 {
		return nil // a notification needs no reply
	}
	if c := q.ID[0]; q.Version != "2.0" || c != '"' && c != '-' && (c < '0' || c > '9') || len(q.ID) > 130 {
		q.ID = nil
		return fail(-32600, "Invalid request")
	}
	var meta map[string]json.RawMessage
	var version string
	json.Unmarshal(q.Params["_meta"], &meta)
	json.Unmarshal(meta[mcpMeta+"protocolVersion"], &version)
	switch {
	case q.Method == "initialize":
		return fail(-32601, "This server supports only stateless MCP "+mcpVersion+".")
	case version == "":
		return fail(-32602, "Missing request metadata")
	case version != mcpVersion:
		out := fail(-32022, "Unsupported protocol version")
		out["error"].(object)["data"] = object{"supported": []string{mcpVersion}}
		return out
	}
	result := object{"resultType": "complete", "_meta": object{mcpMeta + "serverInfo": object{"name": "goreecloud-mobile-commander", "version": hubVersion}}}
	switch q.Method {
	case "server/discover":
		result["supportedVersions"], result["capabilities"] = []string{mcpVersion}, object{"tools": object{}}
		result["ttlMs"], result["cacheScope"] = 300000, "private"
	case "tools/list":
		result["tools"], result["ttlMs"], result["cacheScope"] = tools(), 300000, "private"
	case "tools/call":
		var name string
		var args map[string]json.RawMessage
		json.Unmarshal(q.Params["name"], &name)
		if raw := q.Params["arguments"]; raw != nil && json.Unmarshal(raw, &args) != nil {
			return fail(-32602, "Unexpected parameters")
		}
		if name != "phone_list" && name != "phone_read" {
			return fail(-32602, "Unknown tool")
		}
		text, failed := s.callTool(name, args)
		result["content"], result["isError"] = []object{{"type": "text", "text": text}}, failed
	default:
		return fail(-32601, "Method not supported")
	}
	return object{"jsonrpc": "2.0", "id": q.ID, "result": result}
}

func (s *Store) serveMCP(in io.Reader, out io.Writer) error {
	lines := bufio.NewScanner(in)
	lines.Buffer(make([]byte, 4096), maxFrame)
	write := json.NewEncoder(out)
	write.SetEscapeHTML(false)
	for lines.Scan() {
		if r := s.handle(bytes.TrimSpace(lines.Bytes())); r != nil {
			if err := write.Encode(r); err != nil {
				return err
			}
		}
	}
	return lines.Err()
}
