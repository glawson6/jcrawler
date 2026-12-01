#!/usr/bin/env bash
# Builds the jcrawler CLI image through both Maven paths (Dockerfile + JKube inline), runs a
# smoke command in each, and diffs the image contract (user, workdir, entrypoint, env).
#
# Usage: scripts/docker-smoke.sh [slim|browser]
set -euo pipefail
cd "$(dirname "$0")/.."
VARIANT=${1:-slim}
export JAVA_HOME=${JAVA_HOME:-/Users/tap/.sdkman/candidates/java/21.0.9-oracle}
export PATH="$JAVA_HOME/bin:$PATH"
VERSION=$(./mvnw -q help:evaluate -Dexpression=project.version -DforceStdout -pl :jcrawler-cli)
SUFFIX=""; [ "$VARIANT" = browser ] && SUFFIX="-browser"
IMG="net.taptech.jcrawler/jcrawler-cli:${VERSION}${SUFFIX}"
INLINE_IMG="${IMG}-inline"

echo "== Dockerfile path"
./mvnw -q package -pl :jcrawler-cli -am -Pdocker -Djcrawler.docker.variant="$VARIANT" -DskipTests
docker run --rm "$IMG" version

echo "== JKube inline path"
./mvnw -q k8s:build -pl :jcrawler-cli -Pdocker-inline -Djcrawler.docker.variant="$VARIANT" -Djcrawler.docker.image="net.taptech.jcrawler/jcrawler-cli:${VERSION}" -Djcrawler.docker.tagSuffix="${SUFFIX}-inline" -DskipTests
docker run --rm "$INLINE_IMG" version

echo "== Contract diff (user | workdir | entrypoint | cmd | CRAWLEE_*/JAVA_TOOL_OPTIONS env)"
contract() {
  docker inspect "$1" --format '{{json .Config}}' | python3 -c '
import json, sys
c = json.load(sys.stdin)
env = sorted(e for e in c.get("Env") or [] if e.startswith("CRAWLEE_") or e.startswith("JAVA_TOOL"))
print(" | ".join([c.get("User") or "", c.get("WorkingDir") or "", json.dumps(c.get("Entrypoint")), json.dumps(c.get("Cmd")), " ".join(env)]))'
}
A=$(contract "$IMG"); B=$(contract "$INLINE_IMG")
echo "dockerfile: $A"; echo "jkube:      $B"
[ "$A" = "$B" ] && echo "OK: contracts match" || { echo "FAIL: contracts differ"; exit 1; }

if [ "$VARIANT" = slim ]; then
  echo "== 5-request crawl through the Dockerfile image"
  mkdir -p "$PWD/target/docker-smoke/storage"
  docker run --rm -v "$PWD/target/docker-smoke/storage:/data/storage" "$IMG" crawl https://crawlee.dev --max-requests 5 --output ndjson | head -5
fi
