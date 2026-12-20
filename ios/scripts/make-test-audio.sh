#!/bin/bash
# Makes a made-up talk between two people for the tests: make-test-audio.sh <out.wav>
# macOS reads the sentences aloud. Most synthetic voices sound like one person to the speaker model, even
# at another pitch, so the second voice is one that measures as different (SECOND_VOICE overrides it).
# It does not speak Vietnamese, so its words come out wrong; the first voice's words are right.
set -euo pipefail

out="$1"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

voices="$(say -v '?')"
first="$(sed -nE 's/^(.*[^ ]) +vi_VN .*/\1/p' <<< "$voices" | head -1)"
second="${SECOND_VOICE:-}"
for name in "Grandpa (English (UK))" "Grandpa (English (US))"; do
  if [ -z "$second" ] && grep -qF "$name " <<< "$voices"; then second="$name"; fi
done
[ -n "$first" ] || { echo "Máy này không có giọng đọc tiếng Việt (Linh)" >&2; exit 1; }
[ -n "$second" ] || { echo "Máy này không có giọng thứ hai phù hợp" >&2; exit 1; }
echo "Giọng: $first, $second" >&2

number=0
while IFS= read -r sentence; do
  number=$((number + 1))
  if [ $((number % 2)) -eq 1 ]; then voice="$first"; else voice="$second"; fi
  say -v "$voice" -o "$work/$number.aiff" "$sentence"
  afconvert -f WAVE -d LEI16@16000 -c 1 "$work/$number.aiff" "$work/$number.wav"
done <<'TEXT'
Chào bạn, hôm nay trời rất đẹp, chúng ta cùng đi dạo quanh hồ một vòng nhé
Vâng, tôi cũng thích đi dạo lắm, nhưng buổi chiều tôi phải đi chợ mua rau và cá
Vậy thì buổi sáng chúng ta đi dạo, buổi trưa về nhà nấu cơm, buổi chiều bạn đi chợ
Đồng ý, tôi sẽ mang theo nước uống và một ít trái cây để chúng ta ăn dọc đường
Nhớ mang theo áo mưa nữa, vì dự báo thời tiết nói chiều nay có thể có mưa to
Cảm ơn bạn đã nhắc, tôi sẽ chuẩn bị đầy đủ rồi gọi điện cho bạn trước khi đi
TEXT

python3 -I - "$work" "$number" "$out" <<'PY'
import array, sys, wave

folder, count, out = sys.argv[1], int(sys.argv[2]), sys.argv[3]
RATE, PAUSE = 16000, 1.2

def read(path):
    with wave.open(path) as w:
        return array.array("h", w.readframes(w.getnframes()))

talk = array.array("h")
for n in range(1, count + 1):
    talk += read(f"{folder}/{n}.wav")
    talk += array.array("h", [0] * int(RATE * PAUSE))
with wave.open(out, "wb") as w:
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(RATE)
    w.writeframes(talk.tobytes())
PY
echo "$out"
