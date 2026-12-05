#!/usr/bin/env bash
# Run a command inside WSL (where Docker lives) from the repo root, or from the directory given by WSL_CWD.
# Usage (from Windows Git Bash): wsl.exe -d Ubuntu -- bash scripts/wsl.sh "<command>"
set -euo pipefail
cd "${WSL_CWD:-$(dirname "$(readlink -f "$0")")/..}"
eval "$1"
