#!/bin/sh
# Makes the test videos and the stand-in server's certificate.
set -e
mkdir -p samples
LIVE="-f mp4 -movflags +frag_every_frame+empty_moov+default_base_moof"
SRC="-loglevel error -y -f lavfi -i testsrc2=size=640x360:rate=10:duration=5 -pix_fmt yuv420p"
ffmpeg $SRC -c:v libx264 -preset ultrafast -tune zerolatency -g 10 $LIVE samples/h264.mp4
ffmpeg $SRC -c:v libx265 -preset ultrafast -x265-params keyint=10:min-keyint=10:scenecut=0:bframes=0:log-level=error $LIVE samples/h265.mp4
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=1280x720:rate=15:duration=60 -f lavfi -i sine -shortest -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -movflags +faststart samples/clip.mp4
ffmpeg -loglevel error -y -f lavfi -i testsrc2=size=960x540:rate=1 -frames:v 1 samples/alert.jpg
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:prime256v1 -nodes -keyout samples/key.pem -out samples/cert.pem -days 7300 -subj "/CN=CameraDVR Server" -addext "subjectAltName=DNS:localhost" 2>/dev/null
