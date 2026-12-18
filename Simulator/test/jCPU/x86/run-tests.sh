#!/bin/sh
# Build the x86 emulator and run its JUnit tests.  Needs a JDK (17 or later).
# JUnit 4 and Hamcrest are downloaded into Simulator/build/test-lib unless
# a directory that already holds them is given.
#
# Usage: Simulator/test/jCPU/x86/run-tests.sh [jar directory]
#
# Extra options for the JVM that runs the tests (e.g. a coverage agent) can
# be given in X86_TEST_JAVA_OPTS.
set -e
cd "$(dirname "$0")/../../.."                   # Simulator/
lib=${1:-build/test-lib}
classes=build/x86-test-classes
mkdir -p "$lib" "$classes"
for jar in junit/junit/4.13.2/junit-4.13.2.jar org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar; do
    [ -f "$lib/${jar##*/}" ] || curl -sSfL --retry 5 -o "$lib/${jar##*/}" "https://repo1.maven.org/maven2/$jar"
done

# These need code from other repositories (nasm, jx.compiler).
skip='X86NasmRegressionTest|X86RoundTripTest|X86BinaryTest'
tests=$(ls test/jCPU/x86/*Test.java | grep -Ev "$skip")

# RESERVED.java is listed because its package does not match its directory.
javac -nowarn -encoding UTF-8 -d "$classes" -sourcepath src -cp "$lib/*" \
    src/jCPU/x86/X86*.java src/jCPU/x86/i8086.java src/jCPU/MCS51/graph/RESERVED.java $tests
java $X86_TEST_JAVA_OPTS -Djava.awt.headless=true -cp "$classes:$lib/*" org.junit.runner.JUnitCore \
    $(echo "$tests" | sed 's#test/jCPU/x86/#jCPU.x86.#; s#\.java$##')
