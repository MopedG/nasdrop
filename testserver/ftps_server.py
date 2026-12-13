"""Local FTPS server (explicit TLS, like the FRITZ!Box) for the integration tests.

usage: python ftps_server.py <root-dir> <cert.pem> <port> [masquerade-address]

masquerade-address: address announced for passive data connections, e.g. 10.0.2.2 for the Android emulator.
"""
import sys
from pyftpdlib.authorizers import DummyAuthorizer
from pyftpdlib.handlers import TLS_FTPHandler
from pyftpdlib.servers import FTPServer

root, cert, port = sys.argv[1], sys.argv[2], int(sys.argv[3])
auth = DummyAuthorizer()
auth.add_user("nasdrop", "geheim", root, perm="elradfmwMT")
handler = TLS_FTPHandler
handler.certfile = cert
handler.authorizer = auth
handler.tls_control_required = True
handler.tls_data_required = True
handler.passive_ports = range(60000, 60100)
if len(sys.argv) > 4:
    handler.masquerade_address = sys.argv[4]
FTPServer(("127.0.0.1", port), handler).serve_forever()
