#!/usr/bin/env bash
# install.sh — builds uni-api and installs the jar into the local Maven repository (~/.m2).
# After running this, any local Maven/Gradle project can depend on it.
set -euo pipefail

# ── prerequisite checks ───────────────────────────────────────────────────────

check_java() {
    if ! command -v java &>/dev/null; then
        echo "ERROR: java not found. Install Java 21 or later." >&2
        exit 1
    fi
    local version
    version=$(java -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d. -f1)
    if [[ "$version" -lt 21 ]]; then
        echo "ERROR: Java 21+ required (found Java $version)." >&2
        exit 1
    fi
}

check_mvn() {
    if ! command -v mvn &>/dev/null; then
        echo "ERROR: mvn not found. Install Apache Maven 3.9+." >&2
        exit 1
    fi
}

check_java
check_mvn

# ── install ───────────────────────────────────────────────────────────────────

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

echo "==> Building and installing uni-api to local Maven repository..."
mvn install -DskipTests -q

# Read coordinates from pom.xml (simple grep — works for this flat pom)
GROUP_ID=$(grep -m1 '<groupId>'    pom.xml | sed 's/.*<groupId>\(.*\)<\/groupId>.*/\1/')
ARTIFACT_ID=$(grep -m1 '<artifactId>' pom.xml | sed 's/.*<artifactId>\(.*\)<\/artifactId>.*/\1/')
VERSION=$(grep -m1 '<version>'    pom.xml | sed 's/.*<version>\(.*\)<\/version>.*/\1/')

echo ""
echo "==> Installed: ${GROUP_ID}:${ARTIFACT_ID}:${VERSION}"
echo ""
echo "Add to your Maven pom.xml:"
echo ""
cat <<EOF
    <dependency>
        <groupId>${GROUP_ID}</groupId>
        <artifactId>${ARTIFACT_ID}</artifactId>
        <version>${VERSION}</version>
    </dependency>
EOF
echo ""
echo "Add to your Gradle build.gradle:"
echo ""
echo "    implementation '${GROUP_ID}:${ARTIFACT_ID}:${VERSION}'"
echo ""
