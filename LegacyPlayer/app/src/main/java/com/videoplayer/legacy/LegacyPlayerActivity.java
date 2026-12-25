package com.videoplayer.legacy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.pm.ActivityInfo;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.util.ArrayList;

/**
 * 经典版播放页：全屏横屏 + FLAG_FULLSCREEN（API 1）；
 * VideoView 铺满整屏，标题/上一个/下一个/选集在顶部半透明浮层，单击屏幕显隐（播放时 4 秒自动隐藏），
 * 底部进度条/播放由系统 MediaController 提供。
 */
public class LegacyPlayerActivity extends Activity implements View.OnClickListener {

    private VideoView videoView;
    private TextView titleView;
    private View overlayTop;
    private ArrayList<String> paths;
    private ArrayList<String> titles;
    private int index = 0;
    private final Handler handler = new Handler();
    private float downX, downY;
    private long downTime;

    private final Runnable hideOverlay = new Runnable() {
        public void run() {
            overlayTop.setVisibility(View.GONE);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
        setContentView(R.layout.activity_player);
        videoView = (VideoView) findViewById(R.id.video);
        titleView = (TextView) findViewById(R.id.title);
        overlayTop = findViewById(R.id.overlayTop);
        Button prev = (Button) findViewById(R.id.prev);
        Button next = (Button) findViewById(R.id.next);
        Button episodes = (Button) findViewById(R.id.episodes);
        prev.setOnClickListener(this);
        next.setOnClickListener(this);
        episodes.setOnClickListener(this);

        paths = getIntent().getStringArrayListExtra("paths");
        titles = getIntent().getStringArrayListExtra("titles");
        index = getIntent().getIntExtra("index", 0);
        if (paths == null || paths.size() == 0) {
            finish();
            return;
        }
        MediaController controller = new MediaController(this);
        controller.setAnchorView(videoView);
        videoView.setMediaController(controller);
        videoView.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            public void onCompletion(MediaPlayer mp) {
                playNext();
            }
        });
        videoView.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            public boolean onError(MediaPlayer mp, int what, int extra) {
                Toast.makeText(LegacyPlayerActivity.this, "无法播放该视频", Toast.LENGTH_LONG).show();
                return true;
            }
        });
        playIndex(index);
        scheduleHide();
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideOverlay);
        handler.postDelayed(hideOverlay, 4000);
    }

    private void playIndex(int i) {
        if (i < 0 || i >= paths.size()) return;
        index = i;
        if (titles != null && i < titles.size()) {
            titleView.setText((i + 1) + "/" + paths.size() + "  " + titles.get(i));
        } else {
            titleView.setText((i + 1) + "/" + paths.size());
        }
        final String path = paths.get(i);
        final long saved = LegacyStore.getProgress(this, path);
        if (path.startsWith("content://")) {
            videoView.setVideoURI(android.net.Uri.parse(path));
        } else {
            videoView.setVideoPath(path);
        }
        videoView.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            public void onPrepared(MediaPlayer mp) {
                if (saved > 3000) {
                    int duration = mp.getDuration();
                    long target = saved;
                    if (duration > 0 && target > duration - 3000) target = duration - 3000;
                    if (target > 0) videoView.seekTo((int) target);
                }
                videoView.start();
                scheduleHide();
            }
        });
    }

    private void playNext() {
        if (index + 1 < paths.size()) {
            playIndex(index + 1);
        } else {
            Toast.makeText(this, "已经是最后一个视频了", Toast.LENGTH_SHORT).show();
        }
    }

    private void playPrev() {
        if (index - 1 >= 0) {
            playIndex(index - 1);
        } else {
            Toast.makeText(this, "已经是第一个视频了", Toast.LENGTH_SHORT).show();
        }
    }

    private void showEpisodes() {
        if (titles == null || titles.size() == 0) return;
        CharSequence[] items = new CharSequence[titles.size()];
        for (int i = 0; i < titles.size(); i++) items[i] = (i + 1) + ". " + titles.get(i);
        new AlertDialog.Builder(this)
                .setTitle("选集")
                .setSingleChoiceItems(items, index, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        dialog.dismiss();
                        playIndex(which);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    public void onClick(View v) {
        int id = v.getId();
        if (id == R.id.prev) playPrev();
        else if (id == R.id.next) playNext();
        else if (id == R.id.episodes) showEpisodes();
        scheduleHide();
    }

    /** 单击视频画面：切换顶部浮层显隐。 */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_DOWN) {
            downX = ev.getX();
            downY = ev.getY();
            downTime = System.currentTimeMillis();
        } else if (ev.getAction() == MotionEvent.ACTION_UP) {
            float dx = ev.getX() - downX;
            float dy = ev.getY() - downY;
            if (System.currentTimeMillis() - downTime < 300 && dx * dx + dy * dy < 400) {
                if (overlayTop.getVisibility() == View.VISIBLE) {
                    overlayTop.setVisibility(View.GONE);
                } else {
                    overlayTop.setVisibility(View.VISIBLE);
                    scheduleHide();
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void saveAndPause() {
        try {
            if (paths != null && index >= 0 && index < paths.size()) {
                long pos = videoView.getCurrentPosition();
                LegacyStore.saveProgress(this, paths.get(index), pos);
                videoView.pause();
            }
        } catch (Exception e) {
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveAndPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        try {
            videoView.stopPlayback();
        } catch (Exception e) {
        }
    }
}
