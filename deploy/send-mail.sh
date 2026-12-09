#!/usr/bin/env bash
# Sends one plain-text mail through the application's own SMTP relay.
# Usage: <body on stdin> | deploy/send-mail.sh "Subject line"
#
# Extracted so the deploy notifier and the backup notifier share one copy of the SMTP handling
# below. Two copies of this would be one that drifts, and the parts that are easy to get wrong --
# CRLF line endings, implicit TLS on 465, an empty MAIL_USERNAME -- are exactly the parts nobody
# re-derives correctly the second time.
#
# Reads MAIL_HOST, MAIL_PORT, MAIL_USERNAME, MAIL_PASSWORD, MAIL_FROM and NOTIFY_TO from the
# environment. curl rather than a mail action, deliberately: an action that sends mail is an
# action that is handed the SMTP password.
#
# `set -e` is deliberately NOT in force. curl's exit status is checked explicitly below, because a
# notifier whose failure mode is silence is the one failure mode a notifier must not have.
set -uo pipefail

SUBJECT="${1:?usage: send-mail.sh <subject>  (body on stdin)}"

MAIL_HOST="${MAIL_HOST:-}"
MAIL_PORT="${MAIL_PORT:-}"
MAIL_USERNAME="${MAIL_USERNAME:-}"
MAIL_PASSWORD="${MAIL_PASSWORD:-}"
MAIL_FROM="${MAIL_FROM:-}"
NOTIFY_TO="${NOTIFY_TO:-}"

# An unset recipient is a configuration choice, not a fault: whatever this mail was going to
# report still happened, and failing here would report a red run over a green one.
if [ -z "${NOTIFY_TO}" ]; then
  echo "send-mail: no recipient configured (NOTIFY_TO is empty) - skipping."
  exit 0
fi

# The same fallback application-prod.yml declares as ${MAIL_FROM:${MAIL_USERNAME:}}. An empty
# MAIL_FROM is a supported configuration there, not a missing one -- the authenticated account is
# an address the relay accepts by definition -- so one behaviour across the app and its CI.
SENDER="${MAIL_FROM:-${MAIL_USERNAME}}"
if [ -z "${MAIL_HOST}" ] || [ -z "${SENDER}" ]; then
  echo "send-mail: no relay host, and no MAIL_FROM or MAIL_USERNAME to send as - cannot send." >&2
  exit 1
fi

BODY_FILE="$(mktemp)"
MESSAGE_FILE="$(mktemp)"
trap 'rm -f "${BODY_FILE}" "${MESSAGE_FILE}"' EXIT
cat > "${BODY_FILE}"

{
  # CRLF throughout: SMTP is line-oriented on CRLF, and a bare LF header can be dropped or fold
  # the message into the body depending on the relay.
  printf 'From: %s\r\n' "${SENDER}"
  printf 'To: %s\r\n' "${NOTIFY_TO}"
  printf 'Subject: %s\r\n' "${SUBJECT}"
  printf 'Date: %s\r\n' "$(date -R)"
  printf 'Content-Type: text/plain; charset=UTF-8\r\n'
  printf '\r\n'
  # The body arrives with whatever line endings the caller wrote; normalise it rather than trust
  # it, since a caller writing a heredoc has no reason to think about CRLF.
  sed -e 's/\r$//' -e 's/$/\r/' "${BODY_FILE}"
} > "${MESSAGE_FILE}"

PORT="${MAIL_PORT:-587}"
# 465 is implicit TLS. Everything else upgrades via STARTTLS, and --ssl-reqd makes that upgrade
# mandatory rather than best-effort: a relay that cannot negotiate it must fail loudly instead of
# sending these credentials in the clear.
if [ "${PORT}" = "465" ]; then
  SMTP_URL="smtps://${MAIL_HOST}:${PORT}"
else
  SMTP_URL="smtp://${MAIL_HOST}:${PORT}"
fi

# An unauthenticated relay takes no --user at all; passing an empty one fails the AUTH.
if [ -n "${MAIL_USERNAME}" ]; then
  set -- --user "${MAIL_USERNAME}:${MAIL_PASSWORD}"
else
  set --
fi

curl --silent --show-error --fail --ssl-reqd \
  --url "${SMTP_URL}" \
  --mail-from "${SENDER}" \
  --mail-rcpt "${NOTIFY_TO}" \
  --upload-file "${MESSAGE_FILE}" "$@"
rc=$?
if [ "${rc}" -ne 0 ]; then
  echo "send-mail: NOT sent - curl exited ${rc}." >&2
  exit 1
fi
echo "send-mail: sent to the configured recipient."
