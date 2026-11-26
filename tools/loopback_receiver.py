"""本地回环接收器：接收 send-pcl.ps1 发来的字节，落盘并打印统计。用于离线验证传输链路。"""
import socket
import sys
import hashlib
import os

port = int(sys.argv[1]) if len(sys.argv) > 1 else 19102
out = sys.argv[2] if len(sys.argv) > 2 else r"logs\artifacts\received.bin"

srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
srv.bind(("127.0.0.1", port))
srv.listen(1)
print("listening on 127.0.0.1:%d" % port, flush=True)

conn, _ = srv.accept()
total = 0
digest = hashlib.sha256()
with open(out, "wb") as f:
    while True:
        chunk = conn.recv(65536)
        if not chunk:
            break
        f.write(chunk)
        digest.update(chunk)
        total += len(chunk)
conn.close()
srv.close()
print("received=%d bytes" % total, flush=True)
print("sha256=%s" % digest.hexdigest(), flush=True)
print("saved=%s (%d bytes on disk)" % (out, os.path.getsize(out)), flush=True)
