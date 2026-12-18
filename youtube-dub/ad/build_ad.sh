#!/bin/sh
set -e
cd "$(dirname "$0")"
mkdir -p build/segs
rm -f build/segs/*.mp4 build/segs/*.log build/segs/list.txt build/video_silent.mp4
for i in 0 1 2 3 4 5 6 7; do
  s=$((i*5)); e=$((s+5))
  (node render.cjs --out build/segs/seg_$i.mp4 --audio none --start $s --end $e --crf 18 --preset medium --nob --threads 1 > build/segs/seg_$i.log 2>&1; echo "exit=$?" >> build/segs/seg_$i.log) &
done
wait
for i in 0 1 2 3 4 5 6 7; do
  if [ ! -s build/segs/seg_$i.mp4 ]; then echo "missing segment $i"; exit 1; fi
  printf "file 'seg_%s.mp4'\n" "$i" >> build/segs/list.txt
done
ffmpeg -y -hide_banner -loglevel error -f concat -safe 0 -i build/segs/list.txt -c copy build/video_silent.mp4
ffmpeg -y -hide_banner -loglevel error -i build/video_silent.mp4 -i build/mix.wav -map 0:v:0 -map 1:a:0 -c:v copy -c:a aac -b:a 192k -ar 48000 -ac 2 -t 40 -movflags +faststart loctieng-quangcao-1080x1920.mp4
ffprobe -v error -show_entries format=duration,size,bit_rate -show_entries stream=codec_name,width,height,r_frame_rate,sample_rate,channels -of default=nw=1 loctieng-quangcao-1080x1920.mp4 > build/final_ffprobe.txt
echo "DONE"
