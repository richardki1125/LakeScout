from email.message import EmailMessage
from email.utils import formataddr
from html import escape
import logging
import smtplib
import ssl

from app.core.config import (
    SMTP_FROM_EMAIL,
    SMTP_FROM_NAME,
    SMTP_HOST,
    SMTP_PASSWORD,
    SMTP_PORT,
    SMTP_USER,
)

logger = logging.getLogger(__name__)


def is_smtp_configured() -> bool:
    return bool(SMTP_USER and SMTP_PASSWORD)


def send_password_reset_email(
    to_email: str,
    username: str,
    code: str,
    expire_minutes: int,
) -> str:
    """Send a 6-digit password reset code via Gmail SMTP (STARTTLS or SSL).

    Falls back to printing the code to the server console when SMTP credentials
    are not yet configured in `.env`, so local development remains effortless.
    Returns 'smtp' or 'console'.
    """
    if not is_smtp_configured():
        logger.warning(
            "SMTP_USER / SMTP_PASSWORD nincs beállítva a .env fájlban — "
            "fejlesztői módban konzolra írom a visszaállító kódot."
        )
        print(
            "\n"
            "============================================================\n"
            f"[LakeScout DEV EMAIL] Címzett: {to_email} ({username})\n"
            f"[LakeScout DEV EMAIL] Jelszó-visszaállító kód: {code}\n"
            f"[LakeScout DEV EMAIL] Érvényes: {expire_minutes} percig\n"
            "============================================================\n"
        )
        return "console"

    safe_name = escape(username)
    safe_code = escape(code)

    msg = EmailMessage()
    msg["Subject"] = "LakeScout – Jelszó-visszaállító kód"
    msg["From"] = formataddr((SMTP_FROM_NAME, SMTP_FROM_EMAIL or SMTP_USER))
    msg["To"] = to_email

    plain_body = (
        f"Szia {username}!\n\n"
        f"Jelszó-visszaállítást kértél a LakeScout fiókodhoz.\n"
        f"A 6 jegyű visszaállító kódod: {code}\n\n"
        f"A kód {expire_minutes} percig érvényes és egyszer használható.\n"
        f"Ha nem te kérted ezt az e-mailt, nyugodtan hagyd figyelmen kívül.\n\n"
        f"Üdvözlettel,\nLakeScout csapat"
    )

    html_body = f"""\
<!DOCTYPE html>
<html lang="hu">
<body style="margin:0;padding:24px;background-color:#F2F7F9;font-family:Arial,Helvetica,sans-serif;color:#0F2630;">
  <div style="max-width:480px;margin:0 auto;background:#FFFFFF;border-radius:18px;overflow:hidden;border:1px solid #D6E4EB;">
    <div style="background:linear-gradient(135deg,#0C2E3C,#144B5E,#1F6D82);padding:26px 24px;text-align:center;">
      <h1 style="margin:0;color:#FFFFFF;font-size:24px;letter-spacing:0.5px;">LakeScout</h1>
      <p style="margin:6px 0 0;color:#D9FFFFFF;font-size:13px;">Jelszó-visszaállítás</p>
    </div>
    <div style="padding:26px 24px;">
      <p style="margin:0 0 12px;font-size:15px;">Szia <strong>{safe_name}</strong>!</p>
      <p style="margin:0 0 20px;font-size:14px;line-height:1.5;color:#4F6875;">
        Írd be az alábbi 6 jegyű kódot a LakeScout alkalmazásban az új jelszavad beállításához:
      </p>
      <div style="background:#EBF5F8;border:1px solid #D6E4EB;border-radius:14px;padding:18px;text-align:center;margin-bottom:20px;">
        <span style="font-size:32px;font-weight:bold;letter-spacing:8px;color:#144B5E;">{safe_code}</span>
      </div>
      <p style="margin:0 0 8px;font-size:13px;color:#4F6875;">
        A kód <strong>{expire_minutes} percig</strong> érvényes és csak egyszer használható fel.
      </p>
      <p style="margin:0;font-size:12px;color:#7D96A3;">
        Ha nem te kérted a jelszó-visszaállítást, nyugodtan hagyd figyelmen kívül ezt az üzenetet.
      </p>
    </div>
  </div>
</body>
</html>
"""

    msg.set_content(plain_body)
    msg.add_alternative(html_body, subtype="html")

    ssl_context = ssl.create_default_context()
    if SMTP_PORT == 465:
        with smtplib.SMTP_SSL(SMTP_HOST, SMTP_PORT, context=ssl_context, timeout=15) as server:
            server.login(SMTP_USER, SMTP_PASSWORD)
            server.send_message(msg)
    else:
        with smtplib.SMTP(SMTP_HOST, SMTP_PORT, timeout=15) as server:
            server.ehlo()
            server.starttls(context=ssl_context)
            server.ehlo()
            server.login(SMTP_USER, SMTP_PASSWORD)
            server.send_message(msg)

    return "smtp"
