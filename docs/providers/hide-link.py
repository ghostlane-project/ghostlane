"""Hides a list's address in a link only the Ghostlane app opens.

    python3 hide-link.py 'https://sub.example.com/abc'

Needs the `cryptography` package.
"""

import base64
import hashlib
import hmac
import os
import sys

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey, X25519PublicKey
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat

APP_KEY = "wTJrFbsBqTQ+QwCODPXAPFMYMuVCopdNDJeWmvwnSjI="


def hide_link(address: str, app_key: str = APP_KEY) -> str:
    app = base64.b64decode(app_key)
    pair = X25519PrivateKey.generate()  # for this one link
    mine = pair.public_key().public_bytes(Encoding.Raw, PublicFormat.Raw)
    secret = pair.exchange(X25519PublicKey.from_public_bytes(app)) + mine + app
    padder = padding.PKCS7(128).padder()
    iv = os.urandom(16)
    cipher = Cipher(algorithms.AES(hashlib.sha256(b"ghostlane-crypt2-enc" + secret).digest()), modes.CBC(iv)).encryptor()
    text = cipher.update(padder.update(address.encode()) + padder.finalize()) + cipher.finalize()
    tag = hmac.new(hashlib.sha256(b"ghostlane-crypt2-mac" + secret).digest(), iv + text, hashlib.sha256).digest()
    return "ghostlane://crypt2/" + base64.urlsafe_b64encode(mine + iv + text + tag).decode().rstrip("=")


if __name__ == "__main__":
    print(hide_link(sys.argv[1]))
