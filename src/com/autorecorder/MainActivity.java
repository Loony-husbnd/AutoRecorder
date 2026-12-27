package com.autorecorder;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 설정 화면. 폴더폰 방향키로 조작할 수 있게 위에서 아래로만 배치한다. */
public class MainActivity extends Activity {
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (8 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);

        status = new TextView(this);
        layout.addView(status);

        button(layout, "1. 마이크·저장 권한 허용", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestPermissions(new String[]{
                        Manifest.permission.RECORD_AUDIO,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
        });
        button(layout, "2. 접근성에서 AutoRecorder 켜기", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        button(layout, "3. 배터리 최적화 해제", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!batteryExempt()) {
                    startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:" + getPackageName())));
                }
            }
        });
        button(layout, "녹음 시작/중지 (시험)", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (RecorderService.instance != null) RecorderService.instance.toggleRecording();
                refresh();
            }
        });

        CheckBox keepAwake = new CheckBox(this);
        keepAwake.setText("화면 꺼짐 감지 안정 모드(배터리 더 사용)");
        keepAwake.setChecked(getSharedPreferences(RecorderService.PREFS, MODE_PRIVATE)
                .getBoolean(RecorderService.PREF_KEEP_AWAKE, true));
        keepAwake.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                getSharedPreferences(RecorderService.PREFS, MODE_PRIVATE).edit()
                        .putBoolean(RecorderService.PREF_KEEP_AWAKE, checked).apply();
            }
        });
        layout.addView(keepAwake);

        CheckBox useTorch = new CheckBox(this);
        useTorch.setText("닫은 상태에서 손전등이 켜지면 끄고 녹음");
        useTorch.setChecked(getSharedPreferences(RecorderService.PREFS, MODE_PRIVATE)
                .getBoolean(RecorderService.PREF_USE_TORCH, true));
        useTorch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton button, boolean checked) {
                getSharedPreferences(RecorderService.PREFS, MODE_PRIVATE).edit()
                        .putBoolean(RecorderService.PREF_USE_TORCH, checked).apply();
            }
        });
        layout.addView(useTorch);

        TextView help = new TextView(this);
        help.setText("음량 버튼을 1초 누르면 녹음 시작(진동 1번), 다시 1초 누르면 저장(진동 2번).\n"
                + "긴 진동 1번은 실패입니다.\n저장 위치: 내장 메모리/AutoRecorder");
        layout.addView(help);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
    }

    private void button(LinearLayout parent, String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(listener);
        parent.addView(b);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        refresh();
    }

    private boolean batteryExempt() {
        return ((PowerManager) getSystemService(POWER_SERVICE))
                .isIgnoringBatteryOptimizations(getPackageName());
    }

    private void refresh() {
        boolean permissions = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
        RecorderService service = RecorderService.instance;
        status.setText("권한: " + (permissions ? "허용됨" : "필요")
                + "\n접근성 서비스: " + (service != null ? "켜짐" : "꺼짐")
                + "\n배터리 최적화: " + (batteryExempt() ? "해제됨" : "해제 필요")
                + "\n상태: " + (service != null && service.isRecording() ? "녹음 중" : "대기"));
    }
}
