#!/bin/sh
set -e
cd "$(dirname "$0")"
STARTS="300 3720 6080 10600 15950 19382 24880 31420 35170"
i=1
IN=""
FC=""
AMIX=""
for st in $STARTS; do
  IN="$IN -i audio/vo_$i.mp3"
  FC="$FC[$i:a]aformat=sample_rates=48000:channel_layouts=stereo,highpass=f=70,acompressor=threshold=0.07:ratio=2.6:attack=8:release=120:makeup=1.6,adelay=${st}|${st}[v$i];"
  AMIX="$AMIX[v$i]"
  i=$((i+1))
done
ffmpeg -y -hide_banner -loglevel error -i build/music.wav $IN -filter_complex \
"${FC}${AMIX}amix=inputs=9:normalize=0,volume=1.35,asplit=2[vo][key0];[key0]apad=whole_dur=40[key];[0:a]volume=0.62[m];[m][key]sidechaincompress=threshold=0.035:ratio=7:attack=12:release=280:makeup=1[duck];[duck][vo]amix=inputs=2:normalize=0:duration=longest,alimiter=level_in=1:limit=0.95:attack=5:release=70,atrim=0:40,afade=t=in:st=0:d=0.05,afade=t=out:st=39.25:d=0.75,loudnorm=I=-14:TP=-1.0:LRA=9,aresample=48000[a]" \
-map "[a]" -c:a pcm_s16le build/mix.wav
echo "mix.wav written"
