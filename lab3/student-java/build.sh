#!/usr/bin/env bash
# Compiles the kit and both stages into out/. JDK 25 with StructuredTaskScope preview.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf out && mkdir -p out
javac --enable-preview --release 25 -d out $(find src -name '*.java')
echo "built into $(pwd)/out"
