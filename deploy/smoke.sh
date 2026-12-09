#!/usr/bin/env bash
# Asserts a deployment is actually serving. Usage: deploy/smoke.sh <domain> [legacy-domain]
#   e.g. deploy/smoke.sh app.example.com legacy.example.com
set -uo pipefail

DOMAIN="${1:?usage: smoke.sh <domain> [legacy-domain]}"
LEGACY="${2:-}"
HOST=$(getent hosts "$DOMAIN" 2>/dev/null | awk '{print $1; exit}')
HOST="${HOST:-$(dig +short "$DOMAIN" | head -1)}"

if [ -z "$HOST" ]; then
  echo "smoke: FAIL — cannot resolve $DOMAIN to an address."
  echo "  The exposure checks below test a hostname, and an empty one makes nc report"
  echo "  'closed' without connecting to anything — so they would pass having verified"
  echo "  nothing. Refusing to run them rather than report a green tick that measured"
  echo "  nothing."
  exit 1
fi

fails=0

check() {
  local label="$1" expected="$2" actual="$3"
  if [ "$expected" = "$actual" ]; then
    printf '  ok    %-46s %s\n' "$label" "$actual"
  else
    printf '  FAIL  %-46s expected %s, got %s\n' "$label" "$expected" "$actual"
    fails=$((fails + 1))
  fi
}

echo "== TLS"
issuer=$(echo | openssl s_client -connect "$DOMAIN:443" -servername "$DOMAIN" 2>/dev/null \
         | openssl x509 -noout -issuer 2>/dev/null)
case "$issuer" in
  *"Let's Encrypt"*) printf '  ok    %-46s %s\n' "certificate issuer" "Let's Encrypt" ;;
  *) printf '  FAIL  %-46s %s\n' "certificate issuer" "${issuer:-none}"; fails=$((fails + 1)) ;;
esac
subject=$(echo | openssl s_client -connect "$DOMAIN:443" -servername "$DOMAIN" 2>/dev/null \
          | openssl x509 -noout -subject 2>/dev/null)
case "$subject" in
  *"$DOMAIN"*) printf '  ok    %-46s %s\n' "certificate names the domain" "$DOMAIN" ;;
  *) printf '  FAIL  %-46s %s\n' "certificate names the domain" "${subject:-none}"; fails=$((fails + 1)) ;;
esac

echo "== the PWA"
check "GET / serves the app" 200 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/")"
# The SPA fallback. A 404 here means a cold load of a deep link fails -- which is the load
# that installs the app.
check "GET /routines falls back to index.html" 200 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/routines")"
check "GET /sw.js serves the service worker" 200 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/sw.js")"

echo "== caching"
# `/` and `/routines` are here because they are what a browser actually requests; an
# earlier version checked only /index.html and /sw.js and passed while both navigation
# paths carried no Cache-Control at all. The Caddyfile matches on "not /assets/*" for
# exactly that reason -- the header runs before try_files rewrites the path.
for path in / /index.html /routines /sw.js /manifest.webmanifest; do
  cc=$(curl -sI "https://$DOMAIN$path" | tr -d '\r' | awk -F': ' 'tolower($1)=="cache-control"{print $2}')
  check "no-cache on $path" "no-cache" "${cc:-missing}"
done

# The other half of the same rule: content-hashed bundles must be cacheable for a year,
# or every launch re-downloads the application over gym wifi.
asset=$(curl -s "https://$DOMAIN/" | grep -o '/assets/[A-Za-z0-9._-]*\.js' | head -1)
if [ -n "$asset" ]; then
  cc=$(curl -sI "https://$DOMAIN$asset" | tr -d '\r' | awk -F': ' 'tolower($1)=="cache-control"{print $2}')
  case "$cc" in
    *immutable*) printf '  ok    %-46s %s\n' "immutable on $asset" "immutable" ;;
    *) printf '  FAIL  %-46s %s\n' "immutable on $asset" "${cc:-missing}"; fails=$((fails + 1)) ;;
  esac
else
  printf '  FAIL  %-46s %s\n' "index.html references a hashed bundle" "none found"
  fails=$((fails + 1))
fi

echo "== Exercise images"
# Warns rather than fails: on a fresh volume the first mirror run is still downloading.
img=$(curl -s -o /dev/null -w '%{http_code} %{content_type}' "https://$DOMAIN/media/exercises/Barbell_Squat/0.jpg")
case "$img" in
  "200 image/jpeg"*) printf '  ok    %-46s %s\n' "exercise image served" "$img" ;;
  *) printf '  WARN  %-46s %s\n' "exercise image served" "${img} (first mirror run may still be going)" ;;
esac
check "missing exercise image is a 404" 404 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/media/exercises/Nope/0.jpg")"

echo "== security headers"
# HSTS especially: this is an installed PWA holding a JWT, carried between untrusted
# networks, and without it the first request of a session can be answered by an attacker.
headers=$(curl -sI "https://$DOMAIN/" | tr -d '\r')
for h in Strict-Transport-Security X-Content-Type-Options Referrer-Policy; do
  v=$(printf '%s\n' "$headers" | awk -F': ' -v want="$(echo "$h" | tr 'A-Z' 'a-z')" 'tolower($1)==want{print $2}')
  case "$v" in
    ?*) printf '  ok    %-46s %s\n' "$h" "$v" ;;
    *) printf '  FAIL  %-46s %s\n' "$h" "missing"; fails=$((fails + 1)) ;;
  esac
done

# The policy names the one inline script by the hash of its text, so the page and the header have
# to agree as served, not as committed: a build step that rewrote the script would leave the unit
# test green and every device unthemed. Either header name counts -- it reports only at first.
csp=$(printf '%s\n' "$headers" | awk -F': ' 'tolower($1) ~ /^content-security-policy(-report-only)?$/ && /script-src/{sub(/^[^:]*: /, ""); print}')
command -v python3 >/dev/null 2>&1 || echo "  note  the next check needs python3 and fails without it"
inline_hash=$(curl -s "https://$DOMAIN/" | python3 -c '
import base64, hashlib, re, sys
found = re.search(rb"<script>(.*?)</script>", sys.stdin.buffer.read(), re.S)
print("sha256-" + base64.b64encode(hashlib.sha256(found.group(1)).digest()).decode() if found else "no-inline-script")')
case "$csp" in
  *"'$inline_hash'"*) printf '  ok    %-46s %s\n' "the policy allows the inline theme script" "$inline_hash" ;;
  *) printf '  FAIL  %-46s %s\n' "the policy allows the inline theme script" "page has $inline_hash, policy: ${csp:-missing}"; fails=$((fails + 1)) ;;
esac

echo "== the API"
# 401 rather than 200: the endpoint exists and demands authentication, which is exactly
# what a correctly wired reverse proxy to a running API looks like. A 502 means the api
# container is not up; a 404 means Caddy is not proxying /api at all.
check "GET /api/v1/routines requires auth" 401 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/api/v1/routines")"
# The edge refuses a body over its 16 MB ceiling before the api reads a byte of it. A 401 here
# would mean the ceiling is gone and the body reached the application.
check "an oversized body is refused at the edge" 413 \
  "$(head -c 17000000 /dev/zero | curl -s -o /dev/null -w '%{http_code}' -m 60 -X POST \
       -H 'content-type: application/json' --data-binary @- "https://$DOMAIN/api/v1/auth/login")"

echo "== health"
# What the uptime monitor reads. The overall health, so it is UP only with the database
# reachable; the body is checked as well as the status, because the SPA fallback also answers 200.
health=$(curl -s -m 10 -w ' %{http_code}' "https://$DOMAIN/healthz")
case "$health" in
  *'"status":"UP"'*' 200') printf '  ok    %-46s %s\n' "GET /healthz reports UP" "200" ;;
  *) printf '  FAIL  %-46s %s\n' "GET /healthz reports UP" "${health:-no answer}"; fails=$((fails + 1)) ;;
esac

echo "== what must NOT be exposed"
# Nothing else in this project would ever notice these becoming reachable.
pg=$(nc -z -w 4 "$HOST" 5432 2>/dev/null && echo REACHABLE || echo closed)
check "postgres is not on the public IP" "closed" "$pg"
apidirect=$(nc -z -w 4 "$HOST" 8080 2>/dev/null && echo REACHABLE || echo closed)
check "api is not on the public IP" "closed" "$apidirect"
# Caddy proxies only /api/*, so /actuator/* falls through to the SPA handler and returns
# index.html with 200. A 404 is therefore unreachable here and asserting one fails on a
# correct deployment. What actually matters is that Spring's actuator response is not
# served, so this checks the body rather than the status.
actuator_body=$(curl -s -m 10 "https://$DOMAIN/actuator/health")
case "$actuator_body" in
  *'"status"'*) printf '  FAIL  %-46s %s\n' "actuator is not public" "actuator JSON served"; fails=$((fails + 1)) ;;
  *) printf '  ok    %-46s %s\n' "actuator is not public" "SPA fallback, not actuator" ;;
esac

echo "== MCP"
# The remote MCP endpoint must exist and must refuse an unauthenticated call with a Bearer
# challenge -- a 200 here would mean anyone can reach the tools, a 404 that Caddy lost the route.
mcp_headers=$(curl -s -o /dev/null -D - -X POST -H 'content-type: application/json' \
  --data '{"jsonrpc":"2.0","id":1,"method":"tools/list"}' "https://$DOMAIN/mcp" | tr -d '\r')
check "POST /mcp without a token is refused" 401 \
  "$(printf '%s\n' "$mcp_headers" | awk 'NR==1{print $2}')"
check "the refusal carries a Bearer challenge" "Bearer" \
  "$(printf '%s\n' "$mcp_headers" | awk -F': ' 'tolower($1)=="www-authenticate"{print $2}' | awk '{print $1}')"

echo "== OAuth"
# Sub-project 29. The issuer and the resource must match the public URLs exactly: ChatGPT and
# Claude compare them as strings, and a mismatch fails sign-in with no useful message.
check "authorization-server metadata names this issuer" "https://$DOMAIN" \
  "$(curl -s "https://$DOMAIN/.well-known/oauth-authorization-server" | grep -o '"issuer" *: *"[^"]*"' | sed 's/.*"\([^"]*\)"$/\1/')"
check "protected-resource metadata names /mcp" "https://$DOMAIN/mcp" \
  "$(curl -s "https://$DOMAIN/.well-known/oauth-protected-resource/mcp" | grep -o '"resource" *: *"[^"]*"' | sed 's/.*"\([^"]*\)"$/\1/')"
case "$(printf '%s\n' "$mcp_headers" | awk -F': ' 'tolower($1)=="www-authenticate"{print $2}')" in
  *"resource_metadata=\"https://$DOMAIN/.well-known/oauth-protected-resource/mcp\""*)
    printf '  ok    %-46s %s\n' "the MCP challenge points at its metadata" "resource_metadata" ;;
  *) printf '  FAIL  %-46s %s\n' "the MCP challenge points at its metadata" "missing"; fails=$((fails + 1)) ;;
esac
# An OAuth token is for /mcp only; Caddy refuses it on /api before the api sees it.
check "an OAuth bearer on /api is refused at the edge" 403 \
  "$(curl -s -o /dev/null -w '%{http_code}' -H 'Authorization: Bearer rpr_oat_smoke' "https://$DOMAIN/api/v1/routines")"
# Sub-project 55c: Android verifies App Links against this file; a miss opens share links in the browser.
check "assetlinks.json names the Android app" "fyi.reprise.app" \
  "$(curl -s "https://$DOMAIN/.well-known/assetlinks.json" | grep -o '"package_name":"[^"]*"' | sed 's/.*:"\([^"]*\)"$/\1/')"
check "other /.well-known paths are a 404" 404 \
  "$(curl -s -o /dev/null -w '%{http_code}' "https://$DOMAIN/.well-known/openid-configuration")"
check "the app cannot be framed" "DENY" \
  "$(printf '%s\n' "$headers" | awk -F': ' 'tolower($1)=="x-frame-options"{print $2}')"

if [ -n "$LEGACY" ]; then
  # Serving the app, not redirecting: an installed PWA on the old origin still has to reach /api
  # to push its outbox. curl verifies the certificate, so a host Caddy has no certificate for is
  # 000 here, not a pass.
  echo "== the legacy hostname ($LEGACY)"
  check "GET / on the legacy hostname serves the app" 200 \
    "$(curl -s -o /dev/null -w '%{http_code}' "https://$LEGACY/")"
  check "GET /sw.js on the legacy hostname" 200 \
    "$(curl -s -o /dev/null -w '%{http_code}' "https://$LEGACY/sw.js")"
  check "/api on the legacy hostname reaches the api" 401 \
    "$(curl -s -o /dev/null -w '%{http_code}' "https://$LEGACY/api/v1/routines")"
fi

echo
if [ "$fails" -eq 0 ]; then
  echo "smoke: PASS"
  exit 0
fi
echo "smoke: FAIL ($fails)"
exit 1
