#!/data/data/com.termux/files/usr/bin/bash
# Клипер: ждёт начала стрима и пишет его кусками по 10 минут в Movies/KliperStreams.
# Запуск: ./kliper_watch.sh https://www.twitch.tv/имя_канала
# Один запуск следит за одним каналом. Для нескольких каналов открой несколько сессий Termux.

URL="$1"
if [ -z "$URL" ]; then
  echo "Использование: ./kliper_watch.sh https://www.twitch.tv/имя_канала"
  exit 1
fi

NAME=$(echo "$URL" | sed -E 's#[?].*$##; s#/+$##; s#^.*/##; s#[^A-Za-z0-9_-]#_#g')
OUT="$HOME/storage/movies/KliperStreams"
SEG="${KLIPER_SEG:-600}"
POLL="${KLIPER_POLL:-60}"

for tool in streamlink ffmpeg; do
  if ! command -v "$tool" >/dev/null 2>&1; then
    echo "Не найден $tool. Установи: pkg install -y python ffmpeg && pip install streamlink"
    exit 1
  fi
done

if [ ! -d "$HOME/storage/movies" ]; then
  echo "Нет доступа к памяти телефона. Выполни один раз: termux-setup-storage"
  exit 1
fi

mkdir -p "$OUT"
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock

echo "Слежу за $URL"
echo "Куски записи: $OUT"
echo "Остановить: Ctrl+C"

while true; do
  if streamlink --stream-url "$URL" best >/dev/null 2>&1; then
    STAMP=$(date +%Y%m%d_%H%M%S)
    echo "$(date +%H:%M:%S) стрим идёт, пишу"
    streamlink "$URL" best -O 2>/dev/null | ffmpeg -loglevel error -i - -c copy -bsf:a aac_adtstoasc \
      -f segment -segment_time "$SEG" -reset_timestamps 1 -segment_format mp4 \
      "$OUT/${NAME}_${STAMP}_%03d.mp4"
    echo "$(date +%H:%M:%S) запись остановилась, жду следующий стрим"
  fi
  sleep "$POLL"
done
