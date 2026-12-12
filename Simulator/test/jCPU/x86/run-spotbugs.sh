#!/bin/sh
# Static analysis of the x86 emulator with SpotBugs.  Compiles the emulator,
# runs SpotBugs on the jCPU.x86 classes and fails when it reports more bugs
# than test/jCPU/x86/max-spotbugs.  Lower that number when bugs are fixed.
# SpotBugs is downloaded into Simulator/build/spotbugs (checked against its
# SHA-256) unless a directory with the unpacked release is given.
#
# Usage: Simulator/test/jCPU/x86/run-spotbugs.sh [spotbugs directory]
set -e
cd "$(dirname "$0")/../../.."                   # Simulator/
version=4.8.6
sha256=b9d4d25e53cd4202b2dc19c549c0ff54f8a72fc76a71a8c40dee94422c67ebea
spotbugs=${1:-build/spotbugs/spotbugs-$version}
if [ ! -f "$spotbugs/lib/spotbugs.jar" ]; then
    mkdir -p build/spotbugs
    curl -sSfL --retry 5 -o build/spotbugs/spotbugs.tgz \
        "https://github.com/spotbugs/spotbugs/releases/download/$version/spotbugs-$version.tgz"
    echo "$sha256  build/spotbugs/spotbugs.tgz" | sha256sum -c -
    tar -xzf build/spotbugs/spotbugs.tgz -C build/spotbugs
fi

classes=build/x86-spotbugs-classes
report=build/spotbugs-x86.txt
mkdir -p "$classes"
javac -nowarn -encoding UTF-8 -d "$classes" -sourcepath src \
    src/jCPU/x86/X86*.java src/jCPU/x86/i8086.java src/jCPU/MCS51/graph/RESERVED.java
# Only the x86 classes; the rest of the Simulator is compiled because they use it.
java -jar "$spotbugs/lib/spotbugs.jar" -textui -effort:max -onlyAnalyze 'jCPU.x86.-' \
    -output "$report" "$classes"

max=$(cat test/jCPU/x86/max-spotbugs)
count=$(grep -c . "$report" || true)
echo "$count SpotBugs findings (maximum $max)"
if [ -n "$GITHUB_STEP_SUMMARY" ]; then
    { echo "### $count SpotBugs findings (maximum $max)"; echo '```'; cat "$report"; echo '```'; } >> "$GITHUB_STEP_SUMMARY"
fi
if [ "$count" -gt "$max" ]; then
    cat "$report"
    echo "There are more SpotBugs findings than before. Fix the new ones (listed above)."
    exit 1
fi
if [ "$count" -lt "$max" ]; then
    echo "Fewer findings than the maximum: lower Simulator/test/jCPU/x86/max-spotbugs to $count."
fi
