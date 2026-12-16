set -x
P=com.netlimit.app
python3 -c '
import http.server
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        n=int(self.path[1:]); self.send_response(200); self.send_header("Content-Length",str(n)); self.send_header("Connection","close"); self.end_headers(); self.wfile.write(b"x"*n)
    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"])); self.send_response(200); self.send_header("Content-Length","2"); self.end_headers(); self.wfile.write(b"ok")
http.server.ThreadingHTTPServer(("0.0.0.0",8000),H).serve_forever()
' & SP=$!
adb root; sleep 3; adb wait-for-device
adb install -g app-release.apk
adb shell appops set $P ACTIVATE_VPN allow
get() { local t=$(date +%s.%N); local n=$(adb shell "su 2000 sh -c 'printf \"GET /$1 HTTP/1.0\r\n\r\n\" | nc -q 180 10.0.2.2 8000 | wc -c'"); echo "bytes=$n secs=$(echo "$(date +%s.%N)-$t" | bc)"; }
put() { local t=$(date +%s.%N); local n=$(adb shell "su 2000 sh -c '(printf \"POST / HTTP/1.0\r\nContent-Length: $1\r\n\r\n\"; head -c $1 /dev/zero) | nc -q 180 10.0.2.2 8000 | tail -c 2'"); echo "reply=$n secs=$(echo "$(date +%s.%N)-$t" | bc)"; }
setrate() {
  adb shell am force-stop $P
  adb shell "mkdir -p /data/data/$P/shared_prefs; echo \"<?xml version='1.0' encoding='utf-8'?><map><int name=\\\"down\\\" value=\\\"$1\\\" /><int name=\\\"up\\\" value=\\\"${2:-0}\\\" /></map>\" > /data/data/$P/shared_prefs/cfg.xml; chown -R \$(stat -c %u /data/data/$P):\$(stat -c %u /data/data/$P) /data/data/$P/shared_prefs; restorecon -R /data/data/$P/shared_prefs"
  adb shell am start-foreground-service -n $P/.LimitVpn
  sleep 8
  adb shell ip addr show tun0 || echo "RESULT vpn-not-up"
}
for r in 1; do
  setrate $r
  case $r in 0) s=200000;; 128) s=320000;; 8) s=20000;; 1) s=7500;; esac
  echo "RESULT limit=${r}kbps size=$s $(get $s)"
done
setrate 0 64
echo "RESULT upload limit=64kbps size=160000 $(put 160000)"
setrate 0 1
echo "RESULT upload limit=1kbps size=7500 $(put 7500)"
kill $SP
