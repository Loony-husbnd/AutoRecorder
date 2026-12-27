package com.autorecorder;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.media.MediaScannerConnection;
import android.media.VolumeProvider;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 음량 버튼을 길게 누르면 녹음을 켜고 끈다.
 * 화면이 켜져 있으면 onKeyEvent, 꺼져 있으면 MediaSession의 원격 음량 조절로 버튼을 받는다.
 */
public class RecorderService extends AccessibilityService {
    static final String PREFS = "settings";
    static final String PREF_KEEP_AWAKE = "keep_awake";
    private static final String ACTION_STOP = "com.autorecorder.STOP";
    static final String PREF_USE_TORCH = "use_torch";
    private static final int NOTIFICATION_ID = 1;
    private static final long SAME_PRESS_MS = 3000;

    static RecorderService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audio;
    private Vibrator vibrator;
    private PowerManager power;
    private PowerManager.WakeLock idleLock;   // 화면 꺼짐 상태에서 버튼 감지
    private PowerManager.WakeLock recordLock; // 녹음 중
    private PowerManager.WakeLock pressLock;  // 버튼을 누르는 동안
    private MediaSession session;
    private MediaRecorder recorder;
    private File file;
    private LongPress press;
    private CameraManager camera;
    private final Map<String, Boolean> torchState = new HashMap<String, Boolean>();
    private long lastButtonToggle = -SAME_PRESS_MS;

    /**
     * 폴더2는 닫은 상태에서 아래 버튼을 길게 누르면 버튼 신호를 앱에 주지 않고 손전등을 켠다.
     * 그래서 화면이 꺼진 동안 손전등이 켜지면 버튼을 길게 누른 것으로 본다.
     */
    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            // 등록 직후의 첫 알림은 현재 상태일 뿐이므로 변화로 보지 않는다.
            Boolean before = torchState.put(cameraId, enabled);
            if (before == null || before || !enabled) return;
            if (power.isInteractive() || !getSharedPreferences(PREFS, MODE_PRIVATE)
                    .getBoolean(PREF_USE_TORCH, true)) {
                return;
            }
            try {
                camera.setTorchMode(cameraId, false);
            } catch (Exception e) {
                // 끄지 못하면 손전등이 켜진 채로 남는다.
            }
            press.cancel();
            toggleFromButton();
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                press.cancel();
                listenWhileScreenOff();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                press.cancel();
                stopListeningWhileScreenOff();
            } else if (ACTION_STOP.equals(action)) {
                stopRecording();
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        instance = this;
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        power = (PowerManager) getSystemService(POWER_SERVICE);
        idleLock = newLock("idle");
        recordLock = newLock("record");
        pressLock = newLock("press");
        press = new LongPress(new LongPress.Scheduler() {
            @Override
            public void post(Runnable r, long delayMs) {
                handler.postDelayed(r, delayMs);
            }

            @Override
            public void cancel(Runnable r) {
                handler.removeCallbacks(r);
            }
        }, new LongPress.Listener() {
            @Override
            public void onShortPress(int direction) {
                changeVolume(direction);
            }

            @Override
            public void onLongPress() {
                toggleFromButton();
            }
        });

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(ACTION_STOP);
        registerReceiver(receiver, filter);

        camera = (CameraManager) getSystemService(CAMERA_SERVICE);
        torchState.clear();
        camera.registerTorchCallback(torchCallback, handler);

        if (!power.isInteractive()) listenWhileScreenOff();
    }

    private PowerManager.WakeLock newLock(String name) {
        PowerManager.WakeLock lock =
                power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AutoRecorder:" + name);
        lock.setReferenceCounted(false);
        return lock;
    }

    // 화면이 켜져 있을 때(잠금 화면 포함)
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) {
            return false;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            // 전화벨이 울리거나 통화 중이면 버튼을 가로채지 않는다.
            if (audio.getMode() != AudioManager.MODE_NORMAL) return false;
            press.down(code == KeyEvent.KEYCODE_VOLUME_UP ? 1 : -1);
            return true;
        }
        if (!press.isHeld()) return false;
        press.up();
        return true;
    }

    // 화면이 꺼져 있을 때(폴더를 닫은 상태 포함)
    private void listenWhileScreenOff() {
        stopListeningWhileScreenOff();
        session = new MediaSession(this, "AutoRecorder");
        session.setPlaybackToRemote(
                new VolumeProvider(VolumeProvider.VOLUME_CONTROL_RELATIVE, 100, 50) {
                    @Override
                    public void onAdjustVolume(final int direction) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                onRemoteVolume(direction);
                            }
                        });
                    }
                });
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build());
        session.setActive(true);
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_KEEP_AWAKE, true)) {
            idleLock.acquire();
        }
    }

    private void stopListeningWhileScreenOff() {
        if (session != null) {
            session.release();
            session = null;
        }
        if (idleLock.isHeld()) idleLock.release();
    }

    /** 누르면 +1 또는 -1, 떼면 0이 들어온다. */
    private void onRemoteVolume(int direction) {
        if (session == null) return;
        if (direction == 0) {
            press.up();
        } else if (audio.getMode() == AudioManager.MODE_NORMAL) {
            pressLock.acquire(5000);
            press.down(direction > 0 ? 1 : -1);
        }
    }

    /** 가로챈 짧게 누름은 원래대로 음량을 바꿔 준다. */
    private void changeVolume(int direction) {
        boolean screenOn = power.isInteractive();
        boolean music = audio.isMusicActive();
        if (!screenOn && !music) return; // 원래도 화면이 꺼지면 재생 중일 때만 바뀐다.
        try {
            audio.adjustStreamVolume(
                    music ? AudioManager.STREAM_MUSIC : AudioManager.STREAM_RING,
                    direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                    screenOn ? AudioManager.FLAG_SHOW_UI : 0);
        } catch (SecurityException e) {
            // 방해 금지 모드에서는 벨소리 음량을 바꿀 수 없다.
        }
    }

    /** 한 번 누른 것이 버튼과 손전등 양쪽에서 잡혀도 한 번만 처리한다. */
    private void toggleFromButton() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastButtonToggle < SAME_PRESS_MS) return;
        lastButtonToggle = now;
        toggleRecording();
    }

    boolean isRecording() {
        return recorder != null;
    }

    void toggleRecording() {
        if (isRecording()) stopRecording();
        else startRecording();
    }

    private void startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            fail("앱을 열어 마이크와 저장 권한을 허용해 주세요");
            return;
        }
        File dir = new File(Environment.getExternalStorageDirectory(), "AutoRecorder");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            fail("저장 폴더를 만들 수 없습니다");
            return;
        }
        String name = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        file = new File(dir, name + ".m4a");
        MediaRecorder r = new MediaRecorder();
        try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC);
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            r.setAudioSamplingRate(44100);
            r.setAudioEncodingBitRate(96000);
            r.setOutputFile(file.getAbsolutePath());
            r.prepare();
            r.start();
        } catch (Exception e) {
            r.release();
            file.delete();
            fail("녹음을 시작할 수 없습니다(다른 앱이 마이크 사용 중일 수 있음)");
            return;
        }
        recorder = r;
        recordLock.acquire();
        startForeground(NOTIFICATION_ID, notification());
        vibrator.vibrate(200); // 한 번: 시작
    }

    void stopRecording() {
        if (recorder == null) return;
        try {
            recorder.stop();
            MediaScannerConnection.scanFile(this, new String[]{file.getAbsolutePath()}, null, null);
            vibrator.vibrate(new long[]{0, 150, 150, 150}, -1); // 두 번: 저장
        } catch (RuntimeException e) {
            file.delete(); // 너무 짧아 내용이 없는 녹음
        }
        recorder.release();
        recorder = null;
        if (recordLock.isHeld()) recordLock.release();
        stopForeground(true);
    }

    private Notification notification() {
        PendingIntent stop = PendingIntent.getBroadcast(this, 0,
                new Intent(ACTION_STOP).setPackage(getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), 0);
        return new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("녹음 중")
                .setContentText(file.getName())
                .setUsesChronometer(true)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(android.R.drawable.ic_media_pause, "중지", stop)
                .build();
    }

    private void fail(String message) {
        vibrator.vibrate(1000); // 길게 한 번: 실패
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        if (instance == this) {
            instance = null;
            press.cancel();
            stopRecording();
            stopListeningWhileScreenOff();
            unregisterReceiver(receiver);
            camera.unregisterTorchCallback(torchCallback);
        }
        return super.onUnbind(intent);
    }
}
