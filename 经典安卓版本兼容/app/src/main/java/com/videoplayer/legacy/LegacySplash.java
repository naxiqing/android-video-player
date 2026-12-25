package com.videoplayer.legacy;

import android.app.Activity;
import android.graphics.Color;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 经典版启动动画「一镜到底」（与现代版同款时序/曲线）：
 * 白帧 → 1px 种子长出(44dp) → 放大铺满 → 停留 → 弧线飞到标题左侧 → 白底/内容淡入 →
 * 竖线点动成线 → 滑到文字右侧 → 停一拍 → 折返逐字(从右到左)揭示标题 → 竖线收点淡出。
 *
 * 实现：Handler 逐帧(≈16ms)驱动，复刻现代版 ValueAnimator 单时间轴；缓动曲线是自带的三次贝塞尔求值
 * （不依赖 PathInterpolator，后者 API21+）。属性变换（setScale/Translation/Alpha）需要 API 11+；
 * API 1~10 的老机降级为「白底图标停留 1.2 秒后淡出」。
 */
public class LegacySplash {

    // —— 时序（毫秒，与现代版 SplashTiming 一致） ——
    private static final long WHITE_HOLD = 380, SEED_GROW = 380, FILL_GROW = 520, BIG_HOLD = 1100,
            FLY = 560, FADE_DELAY = 140, FADE = 420, CURSOR_GROW = 240, CURSOR_SLIDE = 360,
            CURSOR_BEAT = 100, REVEAL_PER_CHAR = 120, REVEAL_BASE = 90, CURSOR_SHRINK = 280;
    private static final int SEED_DP = 44, FLY_ARC_DP = 28, MARGIN_DP = 24;

    private static final long SEED_START = WHITE_HOLD;
    private static final long FILL_START = SEED_START + SEED_GROW;
    private static final long HOLD_START = FILL_START + FILL_GROW;
    private static final long FLY_START = HOLD_START + BIG_HOLD;
    private static final long FADE_START = FLY_START + FADE_DELAY;
    private static final long CURSOR_START = FLY_START + FLY;
    private static final long SLIDE_START = CURSOR_START + CURSOR_GROW;
    private static final long SLIDE_END = SLIDE_START + CURSOR_SLIDE;
    private static final long SWEEP_START = SLIDE_END + CURSOR_BEAT;

    // Material 3 风格控制点：Emphasized Decelerate / Standard / Emphasized Accelerate
    private static final float[] ENTER = {0.05f, 0.7f, 0.1f, 1.0f};
    private static final float[] STANDARD = {0.2f, 0f, 0f, 1f};
    private static final float[] EXIT = {0.3f, 0f, 0.8f, 0.15f};

    private final Activity act;
    private final View overlay, mainLayout, headerIcon, titleCursor, splashIcon;
    private final TextView titleText;
    private final Handler handler = new Handler();
    private final float density;
    private final String fullTitle;
    private final int textLen;
    private final long total;
    private int bigSize;
    private long startTime;
    private boolean running;
    private boolean flightMeasured;
    private float flightDx, flightDy, flightScale;
    private boolean cursorShown;
    private float titleWidth;
    private float rightEnd;
    private static LegacySplash current;

    public static void play(Activity act, boolean enabled) {
        cancel();
        if (!enabled) return;
        current = new LegacySplash(act);
        current.start();
    }

    public static void cancel() {
        if (current != null) {
            current.handler.removeCallbacksAndMessages(null);
            current.running = false;
            current = null;
        }
    }

    private LegacySplash(Activity act) {
        this.act = act;
        density = act.getResources().getDisplayMetrics().density;
        overlay = act.findViewById(R.id.splashOverlay);
        splashIcon = act.findViewById(R.id.splashIcon);
        mainLayout = act.findViewById(R.id.mainLayout);
        headerIcon = act.findViewById(R.id.headerIcon);
        titleCursor = act.findViewById(R.id.titleCursor);
        titleText = (TextView) act.findViewById(R.id.titleText);
        fullTitle = titleText.getText().toString();
        textLen = fullTitle.length();
        total = SWEEP_START + REVEAL_BASE + REVEAL_PER_CHAR * textLen + CURSOR_SHRINK;
    }

    private int dp(int v) {
        return (int) (v * density + 0.5f);
    }

    private void start() {
        overlay.setVisibility(View.VISIBLE);
        int w = act.getWindowManager().getDefaultDisplay().getWidth();
        int h = act.getWindowManager().getDefaultDisplay().getHeight();
        bigSize = Math.max(dp(120), Math.min(w, h) - dp(MARGIN_DP) * 2);

        if (LegacyStore.sdkInt() < 11) {
            // API 1~10：无属性动画能力，降级为白底大图标停留后淡出
            ViewGroup.LayoutParams lp = splashIcon.getLayoutParams();
            lp.width = bigSize;
            lp.height = bigSize;
            splashIcon.setLayoutParams(lp);
            handler.postDelayed(new Runnable() {
                public void run() {
                    final AlphaAnimation fade = new AlphaAnimation(1f, 0f);
                    fade.setDuration(300);
                    fade.setAnimationListener(new Animation.AnimationListener() {
                        public void onAnimationStart(Animation a) { }
                        public void onAnimationRepeat(Animation a) { }
                        public void onAnimationEnd(Animation a) {
                            overlay.setVisibility(View.GONE);
                        }
                    });
                    overlay.startAnimation(fade);
                }
            }, 1200);
            return;
        }

        ViewGroup.LayoutParams lp = splashIcon.getLayoutParams();
        lp.width = bigSize;
        lp.height = bigSize;
        splashIcon.setLayoutParams(lp);
        splashIcon.setAlpha(0f);
        splashIcon.setScaleX(1f / bigSize);
        splashIcon.setScaleY(1f / bigSize);
        splashIcon.setTranslationX(0f);
        splashIcon.setTranslationY(0f);
        mainLayout.setAlpha(0f);
        headerIcon.setAlpha(0f);
        titleText.setAlpha(0f);
        titleCursor.setVisibility(View.GONE);
        overlay.setBackgroundColor(0xFFFFFFFF);

        startTime = SystemClock.uptimeMillis();
        running = true;
        handler.post(frame);
    }

    private final Runnable frame = new Runnable() {
        public void run() {
            if (!running) return;
            long t = SystemClock.uptimeMillis() - startTime;
            if (t >= total) {
                render(total);
                finish();
                return;
            }
            render(t);
            handler.postDelayed(this, 16);
        }
    };

    private void render(long t) {
        final ImageView big = (ImageView) splashIcon;
        float seedScale = dp(SEED_DP) / (float) bigSize;

        if (t < SEED_START) {
            big.setAlpha(0f);
        } else if (t < FILL_START) {
            float f = ease(STANDARD, t, SEED_START, SEED_GROW);
            big.setAlpha(f);
            float s = (1f / bigSize) + (seedScale - 1f / bigSize) * f;
            big.setScaleX(s);
            big.setScaleY(s);
        } else if (t < HOLD_START) {
            float f = ease(ENTER, t, FILL_START, FILL_GROW);
            big.setAlpha(1f);
            float s = seedScale + (1f - seedScale) * f;
            big.setScaleX(s);
            big.setScaleY(s);
        } else if (t < FLY_START) {
            big.setAlpha(1f);
            big.setScaleX(1f);
            big.setScaleY(1f);
        } else if (t < CURSOR_START) {
            if (!flightMeasured) {
                flightMeasured = true;
                int[] sl = new int[2];
                int[] hl = new int[2];
                big.getLocationInWindow(sl);
                headerIcon.getLocationInWindow(hl);
                float scx = sl[0] + big.getWidth() / 2f;
                float scy = sl[1] + big.getHeight() / 2f;
                float tcx = hl[0] + headerIcon.getWidth() / 2f;
                float tcy = hl[1] + headerIcon.getHeight() / 2f;
                flightDx = tcx - scx;
                flightDy = tcy - scy;
                flightScale = headerIcon.getWidth() / (float) big.getWidth();
            }
            float f = ease(STANDARD, t, FLY_START, FLY);
            big.setTranslationX(flightDx * f);
            big.setTranslationY(flightDy * f - dp(FLY_ARC_DP) * (float) Math.sin(Math.PI * f));
            float sc = 1f + (flightScale - 1f) * f;
            big.setScaleX(sc);
            big.setScaleY(sc);
        } else {
            if (big.getVisibility() != View.GONE) {
                big.setVisibility(View.GONE);
                headerIcon.setAlpha(1f);
            }
        }

        // 白底 / 主内容错峰淡入淡出
        float fadeF = ease(STANDARD, t, FADE_START, FADE);
        int a = (int) (255 * (1f - fadeF) + 0.5f);
        overlay.setBackgroundColor(Color.argb(Math.max(0, Math.min(255, a)), 255, 255, 255));
        mainLayout.setAlpha(fadeF);

        // 标题揭示：竖线 点→线→右移→停一拍→折返逐字→收点淡出
        if (t >= CURSOR_START) {
            if (!cursorShown) {
                cursorShown = true;
                titleCursor.setVisibility(View.VISIBLE);
                titleCursor.setAlpha(1f);
                titleCursor.setTranslationX(0f);
                titleCursor.setScaleY(0.08f);
                titleText.setAlpha(1f);
                titleWidth = titleText.getPaint().measureText(fullTitle) + 1f;
                ViewGroup.LayoutParams tp = titleText.getLayoutParams();
                tp.width = (int) Math.ceil(titleWidth);
                titleText.setLayoutParams(tp);
                titleText.setGravity(Gravity.RIGHT);
                titleText.setText("");
                rightEnd = titleWidth + dp(5);
            }
            float sweepDur = REVEAL_BASE + REVEAL_PER_CHAR * textLen;
            long sweepEnd = SWEEP_START + (long) sweepDur;
            if (t < SLIDE_START) {
                float f = ease(ENTER, t, CURSOR_START, CURSOR_GROW);
                titleCursor.setScaleY(0.08f + 0.92f * f);
            } else if (t < SLIDE_END) {
                float f = ease(STANDARD, t, SLIDE_START, CURSOR_SLIDE);
                titleCursor.setScaleY(1f);
                titleCursor.setTranslationX(rightEnd * f);
            } else if (t < SWEEP_START) {
                titleCursor.setTranslationX(rightEnd);
            } else if (t < sweepEnd) {
                float f = Math.max(0f, Math.min(1f, (t - SWEEP_START) / sweepDur));
                titleCursor.setTranslationX(rightEnd * (1f - f));
                int revealed = (int) (f * textLen);
                if (revealed > textLen) revealed = textLen;
                titleText.setText(revealed <= 0 ? "" : fullTitle.substring(textLen - revealed));
            } else {
                titleText.setText(fullTitle);
                float f = ease(EXIT, t, sweepEnd, CURSOR_SHRINK);
                titleCursor.setScaleY(1f - 0.92f * f);
                titleCursor.setAlpha(1f - f);
            }
        }
    }

    private void finish() {
        running = false;
        overlay.setVisibility(View.GONE);
        splashIcon.setVisibility(View.GONE);
        mainLayout.setAlpha(1f);
        headerIcon.setAlpha(1f);
        titleText.setAlpha(1f);
        titleText.setGravity(Gravity.LEFT);
        titleText.setText(fullTitle);
        ViewGroup.LayoutParams tp = titleText.getLayoutParams();
        tp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
        titleText.setLayoutParams(tp);
        titleCursor.setVisibility(View.GONE);
        titleCursor.setAlpha(1f);
        titleCursor.setScaleY(1f);
        titleCursor.setTranslationX(0f);
        handler.removeCallbacksAndMessages(null);
        current = null;
    }

    // —— 三次贝塞尔缓动（自实现，API 1 可用的纯数学） ——

    private static float ease(float[] curve, long t, long start, long dur) {
        float x = (t - start) / (float) dur;
        if (x <= 0f) return 0f;
        if (x >= 1f) return 1f;
        return bezier(x, curve[0], curve[1], curve[2], curve[3]);
    }

    private static float bezier(float x, float x1, float y1, float x2, float y2) {
        float lo = 0f, hi = 1f;
        for (int i = 0; i < 20; i++) {
            float mid = (lo + hi) / 2f;
            if (axis(mid, x1, x2) < x) lo = mid;
            else hi = mid;
        }
        float s = (lo + hi) / 2f;
        return axis(s, y1, y2);
    }

    private static float axis(float s, float p1, float p2) {
        float inv = 1f - s;
        return 3f * inv * inv * s * p1 + 3f * inv * s * s * p2 + s * s * s;
    }
}
