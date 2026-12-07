#!/usr/bin/env bash
# Publishes jcrawler to TapTech infrastructure with credentials from 1Password:
#   - Maven artifacts (jars, sources, javadoc, poms, BOM) to https://tooling.taptech.net/repository/maven-{snapshots,releases}/
#   - CLI Docker images to tooling.taptech.net:5000/jcrawler-cli (slim and -browser variants)
#
#   scripts/deploy-nexus.sh                 # both
#   scripts/deploy-nexus.sh --skip-docker   # Maven only
#   scripts/deploy-nexus.sh --skip-maven    # Docker only
#   scripts/deploy-nexus.sh --yes           # no confirmation prompt
#
# Secrets never touch disk: the script re-executes itself under `op run --env-file=scripts/deploy-nexus.env.tpl`,
# Maven reads them through ${env.*} placeholders in scripts/maven-settings-op.xml, and docker login takes the
# password on stdin. Requires: op (signed in), docker, Java 21.
set -euo pipefail

SCRIPT_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
SKIP_DOCKER=0; SKIP_MAVEN=0; ASSUME_YES=0
for arg in "$@"; do
  case "$arg" in
    --skip-docker) SKIP_DOCKER=1 ;;
    --skip-maven) SKIP_MAVEN=1 ;;
    --yes|-y) ASSUME_YES=1 ;;
    *) echo "Unknown flag: $arg" >&2; exit 2 ;;
  esac
done

# Re-exec under 1Password so the TAPTECH_* variables exist for the rest of the script.
if [ -z "${TAPTECH_NEXUS_USER:-}" ]; then
  command -v op >/dev/null 2>&1 || { echo "ERROR: the 1Password CLI (op) is required: brew install 1password-cli" >&2; exit 1; }
  exec op run --env-file="$SCRIPT_DIR/deploy-nexus.env.tpl" -- "$0" "$@"
fi

export JAVA_HOME="${JAVA_HOME:-$HOME/.sdkman/candidates/java/21.0.9-oracle}"
export PATH="$JAVA_HOME/bin:$PATH"
RELEASES_URL="${DEPLOY_RELEASES_URL:-https://tooling.taptech.net/repository/maven-releases/}"
SNAPSHOTS_URL="${DEPLOY_SNAPSHOTS_URL:-https://tooling.taptech.net/repository/maven-snapshots/}"
REGISTRY="${JCRAWLER_DOCKER_REGISTRY:-tooling.taptech.net:5000}"
LOCAL_IMAGE="net.taptech.jcrawler/jcrawler-cli"
REMOTE_IMAGE="$REGISTRY/jcrawler-cli"

cd "$REPO_DIR"
VERSION="$(./mvnw -o -q help:evaluate -Dexpression=project.version -DforceStdout)"
IS_SNAPSHOT=0; [[ "$VERSION" == *-SNAPSHOT ]] && IS_SNAPSHOT=1
DATE_TAG="$(date +%Y%m%d.%H%M%S)"

echo "=== jcrawler deploy to TapTech ==="
echo "  Version:         $VERSION"
[ "$SKIP_MAVEN" -eq 0 ] && echo "  Maven:           $([ $IS_SNAPSHOT -eq 1 ] && echo "$SNAPSHOTS_URL" || echo "$RELEASES_URL") (as $TAPTECH_NEXUS_USER)"
[ "$SKIP_DOCKER" -eq 0 ] && echo "  Docker:          $REMOTE_IMAGE:{$VERSION,latest$([ $IS_SNAPSHOT -eq 1 ] && echo ",$DATE_TAG")} and the -browser variant (as $TAPTECH_REGISTRY_USER)"
echo "  JAVA_HOME:       $JAVA_HOME"
if [ "$ASSUME_YES" -eq 0 ]; then
  read -rp "Proceed? (y/N): " CONFIRM
  [[ "$CONFIRM" =~ ^[Yy]$ ]] || { echo "Aborted."; exit 0; }
fi

if [ "$SKIP_MAVEN" -eq 0 ]; then
  echo ">>> mvn deploy (sources + javadoc via -Prelease, gpg skipped, tests skipped)"
  LOG="$(mktemp -t jcrawler-deploy-XXXXXX.log)"
  set +e
  ./mvnw -s "$SCRIPT_DIR/maven-settings-op.xml" deploy -Prelease -DskipTests -Dgpg.skip \
      -Ddeploy.releases.url="$RELEASES_URL" -Ddeploy.snapshots.url="$SNAPSHOTS_URL" 2>&1 | tee "$LOG"
  MVN_EXIT=${PIPESTATUS[0]}
  set -e
  [ "$MVN_EXIT" -eq 0 ] || { echo "ERROR: mvn deploy failed ($MVN_EXIT); log: $LOG" >&2; exit "$MVN_EXIT"; }
  # The release profile skips Spring Boot repackaging (no fat jars for Maven Central); the CLI's runnable
  # -exec jar is wanted on Nexus, so deploy that one module again without the profile.
  echo ">>> mvn deploy -pl :jcrawler-cli (attaches the -exec jar)"
  set +e
  ./mvnw -s "$SCRIPT_DIR/maven-settings-op.xml" deploy -pl :jcrawler-cli -DskipTests -Dgpg.skip \
      -Ddeploy.releases.url="$RELEASES_URL" -Ddeploy.snapshots.url="$SNAPSHOTS_URL" 2>&1 | tee -a "$LOG"
  MVN_EXIT=${PIPESTATUS[0]}
  set -e
  [ "$MVN_EXIT" -eq 0 ] || { echo "ERROR: CLI deploy failed ($MVN_EXIT); log: $LOG" >&2; exit "$MVN_EXIT"; }
  echo ">>> verifying uploads"
  MISSING=0; CHECKED=0
  while IFS= read -r url; do
    [ -z "$url" ] && continue
    CHECKED=$((CHECKED + 1))
    code="$(curl -s -o /dev/null -w '%{http_code}' -I -u "$TAPTECH_NEXUS_USER:$TAPTECH_NEXUS_PASSWORD" "$url" || true)"
    [ "$code" = "200" ] || { MISSING=$((MISSING + 1)); echo "  $code  $url"; }
  done < <(grep -oE "Uploaded to [^:]+: https?://[^ ]+" "$LOG" | awk '{print $NF}' | grep -v 'maven-metadata\.xml$' | sort -u)
  echo "  checked $CHECKED artifact(s), missing $MISSING"
  [ "$MISSING" -eq 0 ] || { echo "ERROR: artifacts missing after deploy; log: $LOG" >&2; exit 1; }
  rm -f "$LOG"
fi

if [ "$SKIP_DOCKER" -eq 0 ]; then
  command -v docker >/dev/null 2>&1 || { echo "ERROR: docker not found" >&2; exit 1; }
  for variant in "" "-browser"; do
    docker image inspect "$LOCAL_IMAGE:$VERSION$variant" >/dev/null 2>&1 || {
      echo "ERROR: local image $LOCAL_IMAGE:$VERSION$variant not found. Build it with:" >&2
      echo "  ./mvnw -q package -pl :jcrawler-cli -Pdocker -DskipTests$([ -n "$variant" ] && echo " -Djcrawler.docker.variant=browser")" >&2
      exit 1
    }
  done
  echo ">>> docker login $REGISTRY"
  printf '%s' "$TAPTECH_REGISTRY_PASSWORD" | docker login "$REGISTRY" -u "$TAPTECH_REGISTRY_USER" --password-stdin
  trap 'docker logout "$REGISTRY" >/dev/null 2>&1 || true' EXIT
  for variant in "" "-browser"; do
    SRC="$LOCAL_IMAGE:$VERSION$variant"
    TAGS=("$REMOTE_IMAGE:$VERSION$variant" "$REMOTE_IMAGE:latest$variant")
    [ "$IS_SNAPSHOT" -eq 1 ] && TAGS+=("$REMOTE_IMAGE:$DATE_TAG$variant")
    for tag in "${TAGS[@]}"; do
      docker tag "$SRC" "$tag"
      echo ">>> docker push $tag"
      docker push "$tag"
    done
  done
  echo ">>> verifying registry tags"
  curl -s -u "$TAPTECH_REGISTRY_USER:$TAPTECH_REGISTRY_PASSWORD" "https://$REGISTRY/v2/jcrawler-cli/tags/list" || curl -s -u "$TAPTECH_REGISTRY_USER:$TAPTECH_REGISTRY_PASSWORD" "http://$REGISTRY/v2/jcrawler-cli/tags/list" || true
  echo
fi
echo "=== done"
