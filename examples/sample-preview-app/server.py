import http.server
import os
import socket


class PreviewHandler(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        host = self.headers.get("Host", "unknown")
        container = socket.gethostname()
        body = (
            "<!doctype html>"
            "<html lang='en'><head><meta charset='utf-8'>"
            "<title>PR Preview Ready</title>"
            "<style>body{font-family:monospace;background:#0F172A;color:#F8FAFC;padding:2rem;}"
            ".badge{display:inline-block;padding:.25rem .6rem;border:1px solid #22C55E;color:#BBF7D0;border-radius:4px;}"
            "</style></head><body>"
            "<span class='badge'>PREVIEW LIVE</span>"
            f"<h1>PR Preview Deployment</h1>"
            f"<p>Host: <strong>{host}</strong></p>"
            f"<p>Container: <code>{container}</code></p>"
            f"<p>Path: <code>{self.path}</code></p>"
            "</body></html>"
        ).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format, *args):
        return


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "8080"))
    server = http.server.ThreadingHTTPServer(("0.0.0.0", port), PreviewHandler)
    print(f"Sample preview server listening on port {port}", flush=True)
    server.serve_forever()
