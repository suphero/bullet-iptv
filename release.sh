#!/bin/bash
# A release of every app: ./release.sh [check|status|submit] [1.2.3] [--only ios mac tvos android tv]      see docs/releasing.md
set -euo pipefail
cd "$(dirname "$0")"; set -a; . phone/store.env; set +a
exec python3 stores/release.py "$@"
