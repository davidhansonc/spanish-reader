#!/usr/bin/env bash
# Kept for parity with the workflow: fetch the Gutenberg corpus.
# Exit codes: 0 = no change, 10 = corpus changed (rebuild), other = error.
exec python3 "$(dirname "$0")/fetch.py" "$@"
