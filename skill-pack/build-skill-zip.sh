#!/usr/bin/env bash
# Package the jcrawler skill as a single zip for claude.ai / Claude Desktop "Install Skill" or for copying into
# another repo's .claude/skills/. Output: ./dist/jcrawler-<version>.zip
#
#   ./build-skill-zip.sh              # version from ./VERSION (or 0.1.0)
#   VERSION=0.2.0 ./build-skill-zip.sh
set -euo pipefail
cd "$(dirname "$0")"

VERSION="${VERSION:-$(cat VERSION 2>/dev/null || echo 0.1.0)}"
SKILL_DIR="plugins/jcrawler/skills/jcrawler"
OUT_DIR="dist"
STAGE="$OUT_DIR/jcrawler"
ZIP="$OUT_DIR/jcrawler-$VERSION.zip"

rm -rf "$OUT_DIR"
mkdir -p "$STAGE/scripts" "$STAGE/examples"
cp "$SKILL_DIR/SKILL.md" "$STAGE/"
cp "$SKILL_DIR/scripts/"* "$STAGE/scripts/"
cp "$SKILL_DIR/examples/"* "$STAGE/examples/"
(cd "$OUT_DIR" && zip -qr "$(basename "$ZIP")" "$(basename "$STAGE")")
echo "built $ZIP"
