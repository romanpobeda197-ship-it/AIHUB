"""Verify Telegram OIDC identity before calling registration.login_verified_identity.

This module intentionally has no token issuance or public HTTP route: the Core
callback must bind a server-created, one-time state and nonce to the login attempt.
Never accept a Telegram ID supplied directly by the Android client.
"""

import hmac
import re

import jwt

TELEGRAM_ISSUER = "https://oauth.telegram.org"
TELEGRAM_JWKS = "https://oauth.telegram.org/.well-known/jwks.json"


class InvalidTelegramIdentity(ValueError):
    pass


def verify_telegram_id_token(id_token, *, client_id, expected_nonce, jwks_client):
    """Return verified Telegram OIDC subject, or raise InvalidTelegramIdentity.

    jwks_client is a jwt.PyJWKClient bound to TELEGRAM_JWKS and cached for the
    process lifetime. Only the BotFather client ID belongs in the audience.
    """
    if not isinstance(id_token, str) or not 1 <= len(id_token) <= 8192:
        raise InvalidTelegramIdentity("Invalid Telegram identity")
    if not isinstance(client_id, str) or not re.fullmatch(r"[1-9][0-9]{0,15}", client_id):
        raise InvalidTelegramIdentity("Invalid Telegram configuration")
    if not isinstance(expected_nonce, str) or len(expected_nonce) < 32:
        raise InvalidTelegramIdentity("Invalid Telegram login state")

    try:
        header = jwt.get_unverified_header(id_token)
        if header.get("alg") != "RS256":
            raise InvalidTelegramIdentity("Unsupported Telegram signature")
        key = jwks_client.get_signing_key_from_jwt(id_token)
        claims = jwt.decode(
            id_token,
            key.key,
            algorithms=["RS256"],
            audience=client_id,
            issuer=TELEGRAM_ISSUER,
            options={"require": ["iss", "aud", "sub", "iat", "exp"]},
            leeway=30,
        )
    except (jwt.PyJWTError, ValueError, TypeError) as error:
        raise InvalidTelegramIdentity("Invalid Telegram identity") from error

    nonce = claims.get("nonce")
    if not isinstance(nonce, str) or not hmac.compare_digest(nonce, expected_nonce):
        raise InvalidTelegramIdentity("Invalid Telegram login state")
    sub = claims.get("sub")
    # OIDC subject is an opaque identifier. Telegram's documented example has
    # a 19-digit sub and a separate, different numeric profile id.
    if not isinstance(sub, str) or not re.fullmatch(r"[1-9][0-9]{0,63}", sub):
        raise InvalidTelegramIdentity("Invalid Telegram identity")
    if "id" in claims and (type(claims["id"]) is not int or claims["id"] <= 0):
        raise InvalidTelegramIdentity("Invalid Telegram identity")
    return sub
