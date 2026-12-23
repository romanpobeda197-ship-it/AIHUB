"""Verify Telegram OIDC identity before calling registration.login_verified_identity.

This module intentionally has no token issuance or public HTTP route: the Core
callback must bind a server-created, one-time state and nonce to the login attempt.
Never accept a Telegram ID supplied directly by the Android client.
"""

import hmac
import re
from dataclasses import dataclass
from urllib.parse import urlsplit

import jwt

TELEGRAM_ISSUER = "https://oauth.telegram.org"
TELEGRAM_JWKS = "https://oauth.telegram.org/.well-known/jwks.json"


class InvalidTelegramIdentity(ValueError):
    pass


@dataclass(frozen=True)
class VerifiedTelegramProfile:
    subject: str
    display_name: str | None
    avatar_url: str | None


def _display_name(claims):
    for key in ("name", "preferred_username"):
        value = claims.get(key)
        if isinstance(value, str):
            name = " ".join(value.split())[:100].strip()
            if name:
                return name
    return None


def _avatar_url(value):
    if not isinstance(value, str) or not 1 <= len(value) <= 2048:
        return None
    try:
        url = urlsplit(value)
        if (url.scheme == "https"
                and re.fullmatch(r"(?:cdn[0-9]+\.)?telesco\.pe", url.hostname or "")
                and url.port in (None, 443) and url.username is None and url.password is None
                and url.path.startswith("/file/") and not url.fragment):
            return value
    except ValueError:
        pass
    return None


def verify_telegram_id_token(id_token, **validation):
    return verify_telegram_profile(id_token, **validation).subject


def verify_telegram_profile(id_token, *, client_id, expected_nonce, jwks_client):
    """Return profile data from a verified ID token or raise InvalidTelegramIdentity.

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
    # OIDC Core: sub is opaque, case-sensitive, and at most 255 ASCII characters.
    # Preserve it exactly; the optional profile id is not the account identity.
    if not isinstance(sub, str) or not 1 <= len(sub) <= 255 or not sub.isascii():
        raise InvalidTelegramIdentity("Invalid Telegram subject")
    picture = claims.get("picture")
    avatar_url = _avatar_url(picture)
    # Only boolean diagnostics: never log a profile URL or the signed ID token.
    print(f"TELEGRAM_PROFILE picture_present={'picture' in claims} "
          f"picture_accepted={avatar_url is not None}", flush=True)
    return VerifiedTelegramProfile(sub, _display_name(claims), avatar_url)

