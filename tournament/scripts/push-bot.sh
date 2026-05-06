#!/usr/bin/env bash
# push-bot.sh — Upload a bot folder to the Tank Royale tournament upload server.
#
# Usage:
#   ./push-bot.sh <bot-dir> [server-url]
#
# Examples:
#   ./push-bot.sh ./MyBot
#   ./push-bot.sh ./MyBot http://tournament-server:8888
set -euo pipefail

usage() {
    echo "Usage: push-bot.sh <bot-dir> [server-url]"
    echo ""
    echo "  bot-dir     Path to your bot folder"
    echo "  server-url  Upload server URL (default: http://localhost:8888)"
    echo ""
    echo "Examples:"
    echo "  ./push-bot.sh ./MyBot"
    echo "  ./push-bot.sh ./MyBot http://tournament-server:8888"
    exit 1
}

[[ $# -lt 1 ]] && usage

BOT_DIR="${1%/}"
SERVER_URL="${2:-http://localhost:8888}"
BOT_NAME="$(basename "$BOT_DIR")"

if [[ ! -d "$BOT_DIR" ]]; then
    echo "Error: '$BOT_DIR' is not a directory."
    exit 1
fi

echo "Pushing '$BOT_NAME' → $SERVER_URL ..."

count=0
errors=0
while IFS= read -r -d '' file; do
    relative="${file#"$BOT_DIR"/}"
    status=$(curl -s -o /dev/null -w "%{http_code}" \
        -X POST \
        --data-binary "@$file" \
        "$SERVER_URL/upload/$BOT_NAME/$relative")
    if [[ "$status" == "200" ]]; then
        echo "  ✓ $relative"
        ((count++)) || true
    else
        echo "  ✗ $relative (HTTP $status)"
        ((errors++)) || true
    fi
done < <(find "$BOT_DIR" -type f -print0)

echo ""
if [[ $errors -eq 0 ]]; then
    echo "Done! $count file(s) uploaded as '$BOT_NAME'."
else
    echo "Finished with $errors error(s). $count file(s) uploaded."
    exit 1
fi
