#!/usr/bin/env bash
# Makes `jcrawler` available in your shell on Linux and macOS.
#
#   bin/install-jcrawler.sh              # symlink into ~/.local/bin (or /usr/local/bin if writable), else add an alias
#   bin/install-jcrawler.sh --path-only  # only the symlink; fails if no suitable bin dir
#   bin/install-jcrawler.sh --alias-only # only the alias lines in ~/.zshrc and ~/.bashrc
#   bin/install-jcrawler.sh --uninstall  # remove what this script added
#
# Idempotent: re-running updates the link and leaves a single alias block (marked with "# jcrawler launcher").
set -euo pipefail

SCRIPT_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LAUNCHER="$SCRIPT_DIR/jcrawler"
MARK="# jcrawler launcher"
MODE="${1:-auto}"

remove_alias_block() {
  local rc="$1"
  [ -f "$rc" ] || return 0
  if grep -q "$MARK" "$rc"; then
    local tmp; tmp="$(mktemp)"
    grep -v "$MARK" "$rc" > "$tmp" || true
    mv "$tmp" "$rc"
    echo "removed alias from $rc"
  fi
}

add_alias() {
  local rc="$1"
  [ -f "$rc" ] || [ "$rc" = "$HOME/.zshrc" ] || [ "$rc" = "$HOME/.bashrc" ] || return 0
  remove_alias_block "$rc" >/dev/null
  printf '\nalias jcrawler="%s" %s\n' "$LAUNCHER" "$MARK" >> "$rc"
  echo "added:  alias jcrawler=\"$LAUNCHER\"   -> $rc"
}

link_into_path() {
  local target=""
  if [ -d "$HOME/.local/bin" ] && [ -w "$HOME/.local/bin" ]; then target="$HOME/.local/bin"
  elif [ -d /usr/local/bin ] && [ -w /usr/local/bin ]; then target="/usr/local/bin"
  elif [ "$(uname -s)" = "Linux" ]; then mkdir -p "$HOME/.local/bin" && target="$HOME/.local/bin"
  fi
  [ -n "$target" ] || return 1
  ln -sfn "$LAUNCHER" "$target/jcrawler"
  echo "linked: $target/jcrawler -> $LAUNCHER"
  case ":$PATH:" in *":$target:"*) ;; *) echo "note:   $target is not on your PATH; add 'export PATH=\"$target:\$PATH\"' to your shell rc or use --alias-only";; esac
}

case "$MODE" in
  --uninstall)
    for d in "$HOME/.local/bin" /usr/local/bin; do
      if [ -L "$d/jcrawler" ] && [ "$(readlink "$d/jcrawler")" = "$LAUNCHER" ]; then rm "$d/jcrawler" && echo "removed $d/jcrawler"; fi
    done
    remove_alias_block "$HOME/.zshrc"; remove_alias_block "$HOME/.bashrc"
    ;;
  --alias-only)
    add_alias "$HOME/.zshrc"; add_alias "$HOME/.bashrc"
    ;;
  --path-only)
    link_into_path || { echo "no writable bin directory found; use --alias-only" >&2; exit 1; }
    ;;
  auto)
    if ! link_into_path; then
      echo "no writable bin directory found, falling back to shell aliases"
      add_alias "$HOME/.zshrc"; add_alias "$HOME/.bashrc"
    fi
    ;;
  *) echo "usage: $0 [--path-only|--alias-only|--uninstall]" >&2; exit 2;;
esac
echo "open a new shell (or 'source ~/.zshrc') and run: jcrawler version"
