#!/bin/bash
# Writes the answers of the Android speaker classes that ParityTests.swift compares with.
#   make-golden.sh                        the small file kept in the repository
#   make-golden.sh <folder> [cases.bin]   many more, for a check on this computer
# Needs a JDK. The voices are invented; no recording is involved.
set -euo pipefail

root="$(cd "$(dirname "$0")/../.." && pwd)"
java_src="$root/SubtitlesAppSubrimaProject/app/src/main/java/com/example/subtitles/model/transcription/speaker"
classes="$(mktemp -d)"
trap 'rm -rf "$classes"' EXIT

sources=()
for name in VoiceClusters VoiceSession VoiceSum VoiceMean VoiceCodec KnownVoice; do
  sources+=("$java_src/$name.java")
done
javac -encoding UTF-8 -d "$classes" "${sources[@]}" "$root/ios/CaptionCore/Tests/Java/GoldenTraces.java"
run() { java -cp "$classes" com.example.subtitles.model.transcription.speaker.GoldenTraces "$@"; }

if [ $# -eq 0 ]; then
  run sessions 24 2 > "$root/ios/CaptionCore/Tests/CaptionCoreTests/Golden/sessions.txt"
else
  run sessions 400 10 > "$1/sessions.txt"
  if [ $# -gt 1 ]; then run clusters "$2" > "$1/clusters.txt"; fi
fi
