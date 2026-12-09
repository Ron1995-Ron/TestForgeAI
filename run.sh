#!/usr/bin/env bash
# Start TestForge AI locally on http://127.0.0.1:8501 without using Claude Code.
# Usage: ./run.sh   (extra arguments are passed to streamlit)

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")"

STREAMLIT=".venv/bin/streamlit"

if [[ ! -x "$STREAMLIT" ]]; then
    echo "error: $STREAMLIT not found. Create the virtual environment first:" >&2
    echo "  python3 -m venv .venv && .venv/bin/pip install -r requirements.txt" >&2
    exit 1
fi

if [[ ! -f ".env" ]]; then
    echo "warning: .env not found. The app will start, but it cannot reach OpenRouter." >&2
    echo "  Create it with: cp .env.example .env   (then add your key)" >&2
fi

exec "$STREAMLIT" run app.py --server.address 127.0.0.1 --server.port 8501 "$@"
