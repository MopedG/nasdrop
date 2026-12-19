"""Local FTPS server (explicit TLS, like the FRITZ!Box) for the integration tests.

usage: python ftps_server.py <root-dir> <cert.pem> <port> [masquerade-address]

masquerade-address: address announced for passive data connections, e.g. 10.0.2.2 for the Android emulator.
"""
import sys
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import TLS_FTPHandler
import os
import time
from pyftpdlib.servers import FTPServer, ThreadedFTPServer

root, cert, port = sys.argv[1], sys.argv[2], int(sys.argv[3])
auth = DummyAuthorizer()
auth.add_user("nasdrop", "geheim", root, perm="elradfmwMT")


class Handler(TLS_FTPHandler):
    deletes = 0

    def ftp_DELE(self, path):
        # Inside a folder named "Abbruch...": every 50th delete on a connection removes the file but
        # drops the connection before answering, like a FritzBox giving up in the middle of a big delete.
        if "/Abbruch" in path:
            self.deletes += 1
            if self.deletes % 50 == 0:
                self.run_as_current_user(self.fs.remove, path)
                self.close()
                return
        # NASDROP_TEST_HANG=1: deleting a file whose name starts with "haengt" never answers,
        # like a FritzBox stuck on a damaged disk.
        if os.environ.get("NASDROP_TEST_HANG") and os.path.basename(path).startswith("haengt"):
            time.sleep(3600)
        return super().ftp_DELE(path)


handler = Handler
handler.certfile = cert
handler.authorizer = auth
handler.tls_control_required = True
handler.tls_data_required = True
handler.passive_ports = range(60000, 60100)
if len(sys.argv) > 4:
    handler.masquerade_address = sys.argv[4]
# Threaded, so one stuck connection does not block the others (like a real FritzBox).
ThreadedFTPServer(("127.0.0.1", port), handler).serve_forever()
