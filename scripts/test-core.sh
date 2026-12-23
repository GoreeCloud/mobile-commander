#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
build="$(mktemp -d)"
trap 'rm -rf "$build"' EXIT HUP INT TERM
javac --release 8 -Xlint:all,-options -Werror -d "$build" \
  core/src/main/java/com/goreecloud/mobilecommander/core/DiagnosticPolicy.java \
  core/src/test/java/com/goreecloud/mobilecommander/core/DiagnosticPolicyTest.java
java -cp "$build" com.goreecloud.mobilecommander.core.DiagnosticPolicyTest
