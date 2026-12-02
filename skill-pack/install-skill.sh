#!/usr/bin/env bash
# Install the jcrawler skill for Claude Code (symlink into ~/.claude/skills) and prepare the MCP server for
# Claude Desktop. Idempotent.
#
#   ./install-skill.sh            # link skill, warm JBang caches, print the Desktop MCP config entry
#   ./install-skill.sh --uninstall
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
SKILL_SRC="$HERE/plugins/jcrawler/skills/jcrawler"
SKILL_LINK="${CLAUDE_SKILLS_DIR:-$HOME/.claude/skills}/jcrawler"

if [ "${1:-}" = "--uninstall" ]; then
    if [ -L "$SKILL_LINK" ]; then rm "$SKILL_LINK"; echo "removed $SKILL_LINK"; else echo "nothing to remove at $SKILL_LINK"; fi
    echo "Remove the \"jcrawler\" entry from claude_desktop_config.json by hand if you added it."
    exit 0
fi

JBANG="$(command -v jbang || true)"
if [ -z "$JBANG" ]; then
    echo "jbang not found. Install it: brew install jbangdev/tap/jbang   (or: curl -Ls https://sh.jbang.dev | bash -s - app setup)" >&2
    exit 1
fi

mkdir -p "$(dirname "$SKILL_LINK")"
if [ -e "$SKILL_LINK" ] && [ ! -L "$SKILL_LINK" ]; then
    echo "$SKILL_LINK exists and is not a symlink; move it away first." >&2
    exit 1
fi
ln -sfn "$SKILL_SRC" "$SKILL_LINK"
echo "linked $SKILL_LINK -> $SKILL_SRC"

echo "warming JBang caches (first run resolves the jcrawler jars) ..."
"$JBANG" "$SKILL_SRC/scripts/Jcrawler.java" version
echo '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}' | "$JBANG" "$SKILL_SRC/scripts/JcrawlerMcpServer.java" 2>/dev/null | head -1 >/dev/null \
    && echo "MCP server answers initialize"

case "$(uname -s)" in
    Darwin) CFG="$HOME/Library/Application Support/Claude/claude_desktop_config.json" ;;
    Linux)  CFG="$HOME/.config/Claude/claude_desktop_config.json" ;;
    *)      CFG="%APPDATA%\\Claude\\claude_desktop_config.json" ;;
esac
cat <<JSON

Add this to $CFG (merge into "mcpServers"), then restart Claude Desktop:

{
  "mcpServers": {
    "jcrawler": {
      "command": "$JBANG",
      "args": ["$SKILL_SRC/scripts/JcrawlerMcpServer.java"]
    }
  }
}

Claude Code: the skill is active through $SKILL_LINK (check with /skills). To add the MCP server to Claude Code:
  claude mcp add jcrawler -- $JBANG $SKILL_SRC/scripts/JcrawlerMcpServer.java
JSON
