#!/usr/bin/env bash
# Disposable Android-emulator fixture. No third-party streams or credentials.
set -euo pipefail
: "${RUNNER_TEMP:?}"
dir="$RUNNER_TEMP/filorax-local-stream-fixture"
mkdir -p "$dir"
curl -fLsS --retry 2 https://github.com/bluenviron/mediamtx/releases/download/v1.15.5/mediamtx_v1.15.5_linux_amd64.tar.gz -o "$dir/server.tar.gz"
printf '%s  %s\n' 158ebff59739d723a5bb60a7c6c42d908d378609f6237a94e583edd5456f7322 "$dir/server.tar.gz" | sha256sum -c -
tar -xzf "$dir/server.tar.gz" -C "$dir" mediamtx
rtmp_enabled="${ENABLE_RTMP_FIXTURE:-false}"
[[ "$rtmp_enabled" = true || "$rtmp_enabled" = false ]]
cat > "$dir/fixture.yml" <<YML
logLevel: warn
rtspAddress: 127.0.0.1:18554
rtpAddress: 127.0.0.1:18000
rtcpAddress: 127.0.0.1:18001
rtmp: $rtmp_enabled
rtmpAddress: 127.0.0.1:11935
hls: false
webrtc: false
srt: false
paths:
  all_others:
YML
nohup "$dir/mediamtx" "$dir/fixture.yml" > "$dir/server.log" 2>&1 &
for _ in $(seq 1 50); do
    if (echo > /dev/tcp/127.0.0.1/18554) 2>/dev/null; then break; fi
    sleep .2
done
nohup ffmpeg -nostdin -hide_banner -loglevel error -re -f lavfi -i 'color=c=navy:s=160x90:r=12' \
    -c:v libx264 -profile:v baseline -pix_fmt yuv420p -g 12 -preset ultrafast -tune zerolatency \
    -rtsp_transport tcp -f rtsp rtsp://127.0.0.1:18554/fixture > "$dir/publisher.log" 2>&1 &
if [ "$rtmp_enabled" = true ]; then
    nohup ffmpeg -nostdin -hide_banner -loglevel error -re -f lavfi -i 'color=c=teal:s=160x90:r=12' -f lavfi -i 'sine=frequency=440:sample_rate=48000' \
        -c:a aac -b:a 48k -c:v libx264 -profile:v baseline -pix_fmt yuv420p -g 12 -preset ultrafast -tune zerolatency \
        -f flv rtmp://127.0.0.1:11935/rtmp-fixture > "$dir/rtmp-publisher.log" 2>&1 &
fi
for _ in $(seq 1 20); do
    if timeout 3s ffprobe -v error -rtsp_transport tcp -select_streams v:0 -show_entries stream=codec_name \
        -of default=noprint_wrappers=1 rtsp://127.0.0.1:18554/fixture 2>/dev/null | grep -Fx 'codec_name=h264'; then
        if [ "$rtmp_enabled" = false ] || timeout 6s ffprobe -v error -analyzeduration 300000 -probesize 32768 -select_streams v:0 \
            -show_entries stream=codec_name -of default=noprint_wrappers=1 rtmp://127.0.0.1:11935/rtmp-fixture \
            2>/dev/null | grep -Fx 'codec_name=h264'; then
            exit 0
        fi
    fi
    sleep .2
done
cat "$dir/server.log" "$dir/publisher.log" >&2
cat "$dir/rtmp-publisher.log" >&2 2>/dev/null || true
exit 1
