package dz.abdou.musicmute;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.IBinder;
import android.util.Log;

import org.tensorflow.lite.Interpreter;

import java.io.FileInputStream;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;

public class MuteService extends Service {
    private static final int RATE = 16000;
    private static final int WINDOW = 15600; // 0.975 s, YAMNet input
    private static final int SPEECH = 0, SINGING = 24, MUSIC = 132; // YAMNet classes

    private volatile boolean running;
    private Thread worker;
    private MediaProjection projection;
    private AudioManager audio;
    private boolean muted;

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running || intent == null) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("mute", "Music Mute", NotificationManager.IMPORTANCE_LOW));
        Notification note = new Notification.Builder(this, "mute")
                .setContentTitle("Music Mute يعمل")
                .setSmallIcon(android.R.drawable.ic_lock_silent_mode)
                .build();
        startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        audio = getSystemService(AudioManager.class);
        projection = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(intent.getIntExtra("code", 0), intent.getParcelableExtra("data"));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override
            public void onStop() { stopSelf(); }
        }, null);
        running = true;
        worker = new Thread(this::listen);
        worker.start();
        return START_NOT_STICKY;
    }

    private void listen() {
        AudioRecord record = null;
        try (AssetFileDescriptor fd = getAssets().openFd("yamnet.tflite");
             FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            MappedByteBuffer model = in.getChannel()
                    .map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
            Interpreter net = new Interpreter(model);
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            record = new AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(config)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build())
                    .setBufferSizeInBytes(WINDOW * 8)
                    .build();
            record.startRecording();

            float[] window = new float[WINDOW];
            float[][] scores = new float[1][521];
            int silentWhileMuted = 0;
            while (running) {
                // Slide by half a window so decisions arrive about twice a second.
                int half = WINDOW / 2;
                System.arraycopy(window, half, window, 0, WINDOW - half);
                int got = record.read(window, WINDOW - half, half, AudioRecord.READ_BLOCKING);
                if (got < half) break;

                double energy = 0;
                for (float s : window) energy += s * s;
                if (Math.sqrt(energy / WINDOW) < 0.001) {
                    // Some phones capture silence while muted: unmute to listen again.
                    if (muted && ++silentWhileMuted >= 8) {
                        setMuted(false);
                        silentWhileMuted = 0;
                    }
                    continue;
                }
                silentWhileMuted = 0;

                net.run(window, scores);
                float speech = scores[0][SPEECH];
                float music = Math.max(scores[0][MUSIC], scores[0][SINGING]);
                Log.d("MusicMute", "speech=" + speech + " music=" + music);
                // Speech wins over background music.
                if (music > 0.4f && speech < 0.3f) setMuted(true);
                else if (speech > 0.4f || music < 0.2f) setMuted(false);
            }
            net.close();
        } catch (Exception e) {
            Log.e("MusicMute", "capture failed", e);
        } finally {
            if (record != null) record.release();
            setMuted(false);
            stopSelf();
        }
    }

    private synchronized void setMuted(boolean value) {
        if (value == muted) return;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                value ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0);
        muted = value;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (projection != null) projection.stop();
        if (worker != null) worker.interrupt();
        if (audio != null) setMuted(false);
        super.onDestroy();
    }
}
