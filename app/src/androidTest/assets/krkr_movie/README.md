# Synthetic KRKR overlay fixture

The movie contains six seconds of 1280x720, 10 fps H.264 (YUV420p), with red,
green, and blue each displayed for two seconds. No audio or game content.

Regenerate from the project directory with FFmpeg (PowerShell):

    ffmpeg -y -f lavfi -i "color=c=red:s=1280x720:r=10:d=2" -f lavfi -i "color=c=lime:s=1280x720:r=10:d=2" -f lavfi -i "color=c=blue:s=1280x720:r=10:d=2" -filter_complex "[0:v][1:v][2:v]concat=n=3:v=1:a=0[v]" -map "[v]" -c:v libx264 -profile:v baseline -pix_fmt yuv420p -crf 23 -g 10 -threads 2 -movflags +faststart -an app/src/androidTest/assets/krkr_movie/rgb_720p.mp4
