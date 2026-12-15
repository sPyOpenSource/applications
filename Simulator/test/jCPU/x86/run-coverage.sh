#!/bin/sh
# Test coverage of the x86 emulator.  Runs the tests (run-tests.sh) with the
# JaCoCo agent, writes a report of the jCPU.x86 classes (without the tests)
# and fails when the share of covered lines is below
# test/jCPU/x86/min-line-coverage.  Raise that number when tests are added.
# JaCoCo is downloaded into Simulator/build/jacoco (checked against its
# SHA-256) unless a directory with the unpacked release is given.
#
# Usage: Simulator/test/jCPU/x86/run-coverage.sh [jacoco directory]
# Report: Simulator/build/coverage/index.html and coverage.csv
set -e
cd "$(dirname "$0")/../../.."                   # Simulator/
version=0.8.16
sha256=a7b90535b30a7159dab62d8db0b276ed1f7bc73b7c2354d314503cd34b9c00ba
jacoco=${1:-build/jacoco/jacoco-$version}
if [ ! -f "$jacoco/lib/jacocoagent.jar" ]; then
    mkdir -p "$jacoco"
    curl -sSfL --retry 5 -o build/jacoco/jacoco.zip \
        "https://repo1.maven.org/maven2/org/jacoco/jacoco/$version/jacoco-$version.zip"
    echo "$sha256  build/jacoco/jacoco.zip" | sha256sum -c -
    unzip -q -o build/jacoco/jacoco.zip -d "$jacoco"
fi

exec=build/coverage/jacoco.exec
report=build/coverage
mkdir -p "$report"
X86_TEST_JAVA_OPTS="-javaagent:$jacoco/lib/jacocoagent.jar=destfile=$exec,includes=jCPU.x86.*" \
    sh test/jCPU/x86/run-tests.sh

# Report on the emulator classes only, not on the tests.
classes=build/x86-coverage-classes
mkdir -p "$classes"
cp -r build/x86-test-classes/jCPU "$classes/"
find "$classes" -name '*Test.class' -o -name '*Test$*.class' | xargs rm -f
java -jar "$jacoco/lib/jacococli.jar" report "$exec" --classfiles "$classes/jCPU/x86" \
    --sourcefiles src --html "$report" --csv "$report/coverage.csv" --name "x86 emulator" > /dev/null

# coverage.csv: GROUP,PACKAGE,CLASS,INSTRUCTION_MISSED,INSTRUCTION_COVERED,BRANCH_MISSED,BRANCH_COVERED,LINE_MISSED,LINE_COVERED,...
min=$(cat test/jCPU/x86/min-line-coverage)
summary=$(awk -F, 'NR > 1 { lm += $8; lc += $9; bm += $6; bc += $7 }
    END { printf "%.1f %d %d %.1f", 100 * lc / (lm + lc), lc, lm + lc, 100 * bc / (bm + bc) }' "$report/coverage.csv")
set -- $summary
lines=$1
echo "Line coverage $lines% ($2 of $3 lines; minimum $min%), branch coverage $4%"
if [ -n "$GITHUB_STEP_SUMMARY" ]; then
    {
        echo "### Line coverage $lines% (minimum $min%), branch coverage $4%"
        echo '| Class | Lines covered | Lines |'
        echo '|---|---|---|'
        awk -F, 'NR > 1 && $3 !~ /\$/ { t = $8 + $9; if (t > 0) printf "| %s | %.0f%% | %d |\n", $3, 100 * $9 / t, t }' \
            "$report/coverage.csv" | sort -t'|' -k3 -n
    } >> "$GITHUB_STEP_SUMMARY"
fi
if awk -v a="$lines" -v b="$min" 'BEGIN { exit !(a < b) }'; then
    echo "Line coverage fell below the minimum. Add tests for the new code."
    exit 1
fi
if awk -v a="$lines" -v b="$min" 'BEGIN { exit !(a >= b + 1) }'; then
    echo "Line coverage is well above the minimum: raise Simulator/test/jCPU/x86/min-line-coverage to $lines."
fi
