# Wire fixtures

The exact JSON exchanged with installed phone apps. The server's tests check that it produces and reads
these lines; the app's tests check that it reads and produces them. A change here breaks apps that are
already installed, unless it only adds a field or a line.

- `ws-server.jsonl`: every message the server sends on `/ws`.
- `ws-phone.jsonl`: every message the app sends on `/ws`.
- `status.json`: one message of `/status-ws`.
