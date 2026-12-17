package com.mycast.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.ByteBuffer;

public class CastService extends Service {
    private MediaProjection mediaProjection;
    private VirtualDisplay virtualDisplay;
    private ImageReader imageReader;
    private AudioRecord audioRecord;
    private CastServer server;
    private volatile byte[] latestJpeg = new byte[0];
    private boolean isRunning = false;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationChannel channel = new NotificationChannel("cast", "Screen Cast", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        Notification notification = new Notification.Builder(this, "cast")
                .setContentTitle("Casting Screen & Audio")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .build();
        startForeground(1, notification);

        int code = intent.getIntExtra("CODE", -1);
        Intent data = intent.getParcelableExtra("DATA");
        MediaProjectionManager mgr = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        mediaProjection = mgr.getMediaProjection(code, data);

        isRunning = true;
        setupScreenCapture();
        setupAudioCapture();

        try {
            server = new CastServer(8080);
            server.start();
        } catch (Exception ignored) {}

        return START_NOT_STICKY;
    }

    private void setupScreenCapture() {
        int width = 720, height = 1280, dpi = 240;
        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2);
        virtualDisplay = mediaProjection.createVirtualDisplay("CastDisplay", width, height, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader.getSurface(), null, null);

        imageReader.setOnImageAvailableListener(reader -> {
            try (Image img = reader.acquireLatestImage()) {
                if (img != null) {
                    Image.Plane[] planes = img.getPlanes();
                    ByteBuffer buffer = planes[0].getBuffer();
                    int pixelStride = planes[0].getPixelStride();
                    int rowStride = planes[0].getRowStride();
                    int rowPadding = rowStride - pixelStride * width;

                    Bitmap bmp = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888);
                    bmp.copyPixelsFromBuffer(buffer);
                    Bitmap cropped = Bitmap.createBitmap(bmp, 0, 0, width, height);

                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    cropped.compress(Bitmap.CompressFormat.JPEG, 55, out);
                    latestJpeg = out.toByteArray();
                    bmp.recycle();
                    cropped.recycle();
                }
            } catch (Exception ignored) {}
        }, null);
    }

    private void setupAudioCapture() {
        try {
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .build();

            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(44100)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();

            audioRecord = new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(8192)
                    .setAudioPlaybackCaptureConfig(config)
                    .build();
            audioRecord.startRecording();
        } catch (Exception ignored) {}
    }

    class CastServer extends NanoHTTPD {
        public CastServer(int port) { super(port); }

        @Override
        public Response serve(IHTTPSession session) {
            String uri = session.getUri();
            if ("/screen.jpg".equals(uri)) {
                return newFixedLengthResponse(Response.Status.OK, "image/jpeg", new ByteArrayInputStream(latestJpeg), latestJpeg.length);
            } else if ("/audio.pcm".equals(uri)) {
                try {
                    PipedOutputStream pos = new PipedOutputStream();
                    PipedInputStream pis = new PipedInputStream(pos, 16384);
                    new Thread(() -> {
                        byte[] buf = new byte[2048];
                        while (isRunning && audioRecord != null) {
                            int read = audioRecord.read(buf, 0, buf.length);
                            if (read > 0) {
                                try { pos.write(buf, 0, read); pos.flush(); } catch (Exception e) { break; }
                            }
                        }
                    }).start();
                    return newChunkedResponse(Response.Status.OK, "application/octet-stream", pis);
                } catch (Exception ignored) {}
            }

            String html = "<!DOCTYPE html><html><head><meta name='viewport' content='width=device-width,initial-scale=1'>" +
                    "<style>body{margin:0;background:#000;color:#fff;font-family:sans-serif;text-align:center}" +
                    "img{max-width:100%;max-height:90vh}button{padding:12px 24px;font-size:18px;margin:10px;background:#0a84ff;color:#fff;border:none;border-radius:8px}</style></head>" +
                    "<body><button id='btn' onclick='startAudio()'>Tap to Enable Sound</button><br><img id='s' src='/screen.jpg'>" +
                    "<script>setInterval(()=>{document.getElementById('s').src='/screen.jpg?t='+Date.now()},120);" +
                    "async function startAudio(){document.getElementById('btn').style.display='none';" +
                    "const ctx=new(window.AudioContext||window.webkitAudioContext)({sampleRate:44100});" +
                    "const res=await fetch('/audio.pcm');const reader=res.body.getReader();let nextTime=ctx.currentTime;" +
                    "while(true){const{value,done}=await reader.read();if(done)break;" +
                    "const samples=new Int16Array(value.buffer,value.byteOffset,value.byteLength/2);" +
                    "const buf=ctx.createBuffer(1,samples.length,44100);const ch=buf.getChannelData(0);" +
                    "for(let i=0;i<samples.length;i++)ch[i]=samples[i]/32768;" +
                    "const src=ctx.createBufferSource();src.buffer=buf;src.connect(ctx.destination);" +
                    "if(nextTime<ctx.currentTime)nextTime=ctx.currentTime;src.start(nextTime);nextTime+=buf.duration;}}</script></body></html>";
            return newFixedLengthResponse(html);
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        if (server != null) server.stop();
        if (virtualDisplay != null) virtualDisplay.release();
        if (mediaProjection != null) mediaProjection.stop();
        if (audioRecord != null) { audioRecord.stop(); audioRecord.release(); }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
          }
                      
