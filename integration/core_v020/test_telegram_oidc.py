import time
import unittest
import sys
from pathlib import Path

import jwt
from cryptography.hazmat.primitives.asymmetric import rsa

sys.path.insert(0, str(Path(__file__).parent / "app"))
from telegram_oidc import InvalidTelegramIdentity, verify_telegram_id_token
from registration import normalize_identity


class _SigningKey:
    def __init__(self, key):
        self.key = key


class _Keys:
    def __init__(self, key):
        self.key = key

    def get_signing_key_from_jwt(self, token):
        return _SigningKey(self.key)


class TelegramOidcTest(unittest.TestCase):
    def setUp(self):
        self.private = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        self.keys = _Keys(self.private.public_key())
        self.nonce = "n" * 32

    def token(self, **overrides):
        now = int(time.time())
        claims = dict(
            iss="https://oauth.telegram.org", aud="12345", sub="987654321",
            id=987654321, nonce=self.nonce, iat=now, exp=now + 120,
        )
        claims.update(overrides)
        return jwt.encode(claims, self.private, algorithm="RS256")

    def verify(self, token):
        return verify_telegram_id_token(
            token, client_id="12345", expected_nonce=self.nonce, jwks_client=self.keys,
        )

    def test_valid_telegram_identity(self):
        self.assertEqual("987654321", self.verify(self.token()))
        self.assertEqual("1234123412341234123", self.verify(self.token(sub="1234123412341234123")))

    def test_bad_signature_wrong_audience_expiry_and_nonce_are_rejected(self):
        for token in (
            jwt.encode({"sub": "987654321"}, "attacker" * 8, algorithm="HS256"),
            self.token(aud="another-bot"),
            self.token(iss="https://impostor.example"),
            self.token(exp=int(time.time()) - 120),
            self.token(iat=int(time.time()) + 120),
            self.token(nonce="x" * 32),
            self.token(sub=""),
            self.token(sub="a" * 256),
            self.token(sub="тест"),
            self.token(sub=123),
        ):
            with self.subTest(token=token[:12]):
                with self.assertRaises(InvalidTelegramIdentity):
                    self.verify(token)

    def test_opaque_subject_is_preserved_and_profile_id_is_not_identity(self):
        for sub in ("AbC-xyz_01", "abc-xyz_01", "000123", "s" * 255):
            for profile_id in (None, "987654321", -1):
                with self.subTest(sub=sub, profile_id=profile_id):
                    self.assertEqual(sub, self.verify(self.token(sub=sub, id=profile_id)))
                    self.assertEqual(sub, normalize_identity("telegram", sub))

    def test_registration_rejects_invalid_subjects(self):
        for sub in (None, 123, "", "a" * 256, "тест"):
            with self.subTest(sub=sub):
                with self.assertRaises(ValueError):
                    normalize_identity("telegram", sub)


if __name__ == "__main__":
    unittest.main()

