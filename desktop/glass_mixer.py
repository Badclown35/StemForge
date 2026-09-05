import os
import sys
import json
import threading
from http.server import HTTPServer, BaseHTTPRequestHandler
import urllib.parse
import webbrowser

try:
    import webview
    HAS_WEBVIEW = True
except Exception:
    HAS_WEBVIEW = False

class StemMixerServer:
    def __init__(self, stems_dir, mode="4-stem"):
        self.stems_dir = os.path.abspath(stems_dir)
        self.mode = mode
        self.port = 0
        self.httpd = None
        self.server_thread = None
        self.html_path = os.path.join(os.path.dirname(__file__), "mixer_ui", "index.html")

    def get_tracks_meta(self):
        meta = []
        if self.mode == "2-stem":
            definitions = [
                ("Vocals", "vocals.wav", "#ee75d2", "🎤"),
                ("Instrumental", "instrumental.wav", "#75d8ee", "🎸")
            ]
        elif self.mode == "4-stem":
            definitions = [
                ("Vocals", "vocals.wav", "#ee75d2", "🎤"),
                ("Drums", "drums.wav", "#75d8ee", "🥁"),
                ("Bass", "bass.wav", "#deee75", "🎵"),
                ("Melody (Other)", "other.wav", "#9375ee", "🎹")
            ]
        else: # 6-stem
            definitions = [
                ("Vocals", "vocals.wav", "#ee75d2", "🎤"),
                ("Drums", "drums.wav", "#75d8ee", "🥁"),
                ("Bass", "bass.wav", "#deee75", "🎵"),
                ("Guitar", "guitar.wav", "#ee7575", "🎸"),
                ("Piano", "piano.wav", "#deee75", "🎹"),
                ("Other", "other.wav", "#9375ee", "🎼")
            ]

        for name, fname, color, icon in definitions:
            fpath = os.path.join(self.stems_dir, fname)
            if os.path.exists(fpath):
                meta.append({
                    "name": name,
                    "filename": fname,
                    "color": color,
                    "icon": icon
                })
        return meta

    def start(self):
        outer = self
        class RequestHandler(BaseHTTPRequestHandler):
            def log_message(self, format, *args):
                pass

            def do_GET(self):
                if self.path in ("/", "/index.html"):
                    if not os.path.exists(outer.html_path):
                        self.send_error(404, "index.html not found")
                        return
                    with open(outer.html_path, "rb") as f:
                        data = f.read()
                    self.send_response(200)
                    self.send_header("Content-Type", "text/html; charset=utf-8")
                    self.send_header("Content-Length", str(len(data)))
                    self.end_headers()
                    self.wfile.write(data)

                elif self.path == "/api/tracks":
                    tracks = outer.get_tracks_meta()
                    payload = json.dumps({"mode": outer.mode, "tracks": tracks}).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Access-Control-Allow-Origin", "*")
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)

                elif self.path.startswith("/audio/"):
                    fname = urllib.parse.unquote(self.path[len("/audio/"):])
                    fpath = os.path.join(outer.stems_dir, fname)
                    if not os.path.exists(fpath):
                        self.send_error(404, "Audio file not found")
                        return

                    fsize = os.path.getsize(fpath)
                    range_header = self.headers.get("Range")

                    if range_header:
                        try:
                            range_match = range_header.strip().lower().replace("bytes=", "")
                            start_str, end_str = range_match.split("-")
                            start = int(start_str) if start_str else 0
                            end = int(end_str) if end_str else fsize - 1
                            length = end - start + 1

                            self.send_response(206)
                            self.send_header("Content-Type", "audio/wav")
                            self.send_header("Content-Range", f"bytes {start}-{end}/{fsize}")
                            self.send_header("Content-Length", str(length))
                            self.send_header("Accept-Ranges", "bytes")
                            self.end_headers()

                            with open(fpath, "rb") as f:
                                f.seek(start)
                                self.wfile.write(f.read(length))
                        except Exception:
                            self.send_error(500)
                    else:
                        self.send_response(200)
                        self.send_header("Content-Type", "audio/wav")
                        self.send_header("Content-Length", str(fsize))
                        self.send_header("Accept-Ranges", "bytes")
                        self.end_headers()
                        with open(fpath, "rb") as f:
                            self.wfile.write(f.read())
                else:
                    self.send_error(404)

        self.httpd = HTTPServer(("127.0.0.1", 0), RequestHandler)
        self.port = self.httpd.server_port
        self.server_thread = threading.Thread(target=self.httpd.serve_forever, daemon=True)
        self.server_thread.start()
        return f"http://127.0.0.1:{self.port}"

    def stop(self):
        if self.httpd:
            self.httpd.shutdown()
            self.httpd.server_close()

_active_server = None

def launch_glass_mixer(stems_dir, mode="4-stem"):
    global _active_server
    if _active_server:
        try:
            _active_server.stop()
        except Exception:
            pass
    server = StemMixerServer(stems_dir, mode)
    _active_server = server
    url = server.start()

    def _run_webview():
        try:
            webview.create_window(
                title="StemSplit // Vision Glass Live Mixer",
                url=url,
                width=1060,
                height=740,
                min_size=(820, 580),
                background_color="#07050f"
            )
            webview.start()
        except Exception as e:
            print(f"[GlassMixer] pywebview failed: {e}. Opening browser fallback...")
            webbrowser.open(url)

    if HAS_WEBVIEW:
        t = threading.Thread(target=_run_webview, daemon=True)
        t.start()
    else:
        webbrowser.open(url)

if __name__ == "__main__":
    test_dir = sys.argv[1] if len(sys.argv) > 1 else "test_output"
    launch_glass_mixer(test_dir, "2-stem")
