package com.videoplayer.legacy;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import java.util.ArrayList;

/** 经典版播放页：VideoView + MediaController（都是 API 1 就有的），支持上一个/下一个/选集/续播/退出暂停。 */
public class LegacyPlayerActivity extends Activity implements View.OnClickListener {

    private VideoView videoView;
    private TextView titleView;
    private ArrayList<String> paths;
    private ArrayList<String> titles;
    private int index = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);
        videoView = (VideoView) findViewById(R.id.video);
        titleView = (TextView) findViewById(R.id.title);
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
        try {
            videoView.stopPlayback();
        } catch (Exception e) {
        }
    }
}
