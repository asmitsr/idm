package codex

import (
	"os"
	"path/filepath"
	"testing"
)

func TestTurnMetadataKeepsOnlyTheLatestUncompactedRequest(t *testing.T) {
	path := filepath.Join(t.TempDir(), "rollout.jsonl")
	records := `{"type":"turn_context","payload":{"turn_id":"t1","model":"m"}}
{"type":"event_msg","payload":{"type":"token_count","info":{"last_token_usage":{"total_tokens":100}}}}
{"type":"turn_context","payload":{"turn_id":"t2","model":"m"}}
{"type":"token_usage_record","payload":{"turn_id":"t2","turn_token_usage":{"total_tokens":320}}}
{"type":"event_msg","timestamp":"1970-01-01T00:00:10.111Z","payload":{"type":"token_count","info":{"model_context_window":4096,"last_token_usage":{"total_tokens":170,"cached_input_tokens":34}}}}
{"type":"event_msg","payload":{"type":"token_count","info":null}}
`
	read := func() map[string]*TurnMeta {
		t.Helper()
		if err := os.WriteFile(path, []byte(records), 0600); err != nil {
			t.Fatal(err)
		}
		turns, err := readTurnMeta(path)
		if err != nil {
			t.Fatal(err)
		}
		return turns
	}
	turns := read()
	last := turns["t2"].Last
	if turns["t1"].Last != nil || last == nil || last.Window != 4096 || last.Total != 170 ||
		last.Cached != 34 || last.TimestampMs != 10111 {
		t.Fatalf("unexpected latest request: %+v", last)
	}
	if string(turns["t2"].Usage) != `{"total_tokens":320}` {
		t.Fatal("per-turn billing data changed")
	}
	records += `{"type":"compacted","payload":{}}
`
	if read()["t2"].Last != nil {
		t.Fatal("a pre-compaction request was restored")
	}
	records += `{"type":"event_msg","payload":{"type":"token_count","info":{"last_token_usage":{"total_tokens":11}}}}
`
	if got := read()["t2"].Last; got == nil || got.Total != 11 || got.TimestampMs != 0 {
		t.Fatalf("unexpected post-compaction request: %+v", got)
	}
}
