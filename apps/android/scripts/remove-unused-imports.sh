#!/bin/sh
# Removes unused imports from the Kotlin files given (the commit hook passes those staged), as
# apps/android/.editorconfig limits ktlint to that one rule. With no files, all of the app's.
command -v ktlint >/dev/null 2>&1 || {
  echo "ktlint is needed to remove unused Kotlin imports: brew install ktlint" >&2
  exit 1
}
if [ "$#" -eq 0 ]; then
  cd "$(dirname "$0")/.." && exec ktlint -F '**/*.kt' '**/*.kts' '!**/build/**'
fi
exec ktlint -F "$@"
