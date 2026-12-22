package dz.abdou.musicmute;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        Button start = new Button(this);
        start.setText("تشغيل");
        start.setOnClickListener(v -> begin());
        Button stop = new Button(this);
        stop.setText("إيقاف");
        stop.setOnClickListener(v -> stopService(new Intent(this, MuteService.class)));
        layout.addView(start);
        layout.addView(stop);
        setContentView(layout);
    }

    private void begin() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            String[] wanted = Build.VERSION.SDK_INT >= 33
                    ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[]{Manifest.permission.RECORD_AUDIO};
            requestPermissions(wanted, 1);
            return;
        }
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        startActivityForResult(manager.createScreenCaptureIntent(), 2);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == 2 && result == RESULT_OK) {
            startForegroundService(new Intent(this, MuteService.class)
                    .putExtra("code", result).putExtra("data", data));
        }
    }
}
