package com.example.negar;

import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.Uri;
import android.widget.HorizontalScrollView;
import android.provider.MediaStore;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** نمایش تمام‌صفحه: ورق زدن، زوم، پخش ویدیو، اسلایدشو */
class Viewer extends FrameLayout {
    private final MainActivity app;
    private final List<Item> items;
    private int index;
    private final ImageView image;
    private final VideoView video;
    private final TextView title, heart;
    private final LinearLayout actions;
    private boolean slideshow;
    private float zoom = 1;
    private SensorEventListener tilt;
    private final Runnable advance = new Runnable() {
        public void run() {
            show((index + 1) % Viewer.this.items.size(), 1);
            postDelayed(this, 3000);
        }
    };

    Viewer(MainActivity app, List<Item> items, int start) {
        super(app);
        this.app = app;
        this.items = items;
        setBackgroundColor(app.bg());
        setClickable(true);
        image = new ImageView(app);
        addView(image);
        video = new VideoView(app);
        MediaController controls = new MediaController(app);
        controls.setAnchorView(video);
        video.setMediaController(controls);
        addView(video, new LayoutParams(-1, -1, Gravity.CENTER));
        title = app.text("", 14, app.fg());
        title.setBackground(app.glass(24));
        title.setPadding(app.dp(18), app.dp(8), app.dp(18), app.dp(8));
        LayoutParams top = new LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        top.topMargin = app.dp(14);
        addView(title, top);

        actions = new LinearLayout(app);
        actions.setBackground(app.glass(32));
        LayoutParams bottom = new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bottom.bottomMargin = app.dp(64);
        HorizontalScrollView scroller = new HorizontalScrollView(app);
        scroller.addView(actions);
        addView(scroller, bottom);
        if (app.inTrash) {
            button("بازیابی", () -> app.system(MediaStore.createTrashRequest(app.getContentResolver(),
                    Collections.singletonList(items.get(index).uri), false)));
            button("حذف دائمی", () -> app.system(MediaStore.createDeleteRequest(app.getContentResolver(),
                    Collections.singletonList(items.get(index).uri))));
            heart = new TextView(app);
        } else {
            button("اشتراک", this::share);
            heart = button("♡", this::favorite);
            button("ⓘ", this::info);
            button("▶", () -> {
                slideshow = !slideshow;
                removeCallbacks(advance);
                if (slideshow) postDelayed(advance, 1500);
                chrome(!slideshow);
            });
            button("🗑", () -> app.system(MediaStore.createTrashRequest(app.getContentResolver(),
                    Collections.singletonList(items.get(index).uri), true)));
        }
        if (!app.inTrash) {
            button("ویرایش", () -> {
                if (!items.get(index).video) app.edit(items.get(index));
            });
            button("🔒", () -> app.toggleHidden(items.get(index)));
            button("3D", this::depth);
        }
        button("✕", app::closeViewer);
        gestures();
        show(start, 0);
        setScaleX(0.85f);
        setScaleY(0.85f);
        setAlpha(0);
        animate().scaleX(1).scaleY(1).alpha(1).setDuration(260).start();
    }

    private TextView button(String label, Runnable action) {
        TextView t = app.text(label, 17, MainActivity.BLUE);
        t.setPadding(app.dp(15), app.dp(13), app.dp(15), app.dp(13));
        t.setOnClickListener(v -> action.run());
        actions.addView(t);
        return t;
    }

    private void chrome(boolean visible) {
        title.setVisibility(visible ? VISIBLE : GONE);
        actions.setVisibility(visible ? VISIBLE : GONE);
    }

    private void show(int i, int direction) {
        index = i;
        Item item = items.get(i);
        zoom = 1;
        image.setScaleX(1);
        image.setScaleY(1);
        image.setTranslationY(0);
        video.stopPlayback();
        video.setVisibility(item.video ? VISIBLE : GONE);
        image.setVisibility(item.video ? GONE : VISIBLE);
        if (item.video) {
            video.setVideoURI(item.uri);
            video.start();
        } else {
            try {
                image.setImageDrawable(ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(app.getContentResolver(), item.uri), (d, info, s) -> {
                            int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                            d.setTargetSampleSize(Math.max(1, max / 2048));
                        }));
            } catch (Exception e) {
                image.setImageDrawable(null);
            }
            image.setTranslationX(direction * getWidth() * 0.4f);
            image.animate().translationX(0).setDuration(240).start();
        }
        title.setText(MainActivity.date(item.date, "d MMMM yyyy") + "\n" + MainActivity.date(item.date, "HH:mm"));
        heart.setText(favorites().contains(String.valueOf(item.id)) ? "♥" : "♡");
    }

    private Set<String> favorites() {
        return new HashSet<>(app.prefs.getStringSet("fav", new HashSet<>()));
    }

    private void favorite() {
        Set<String> set = favorites();
        String id = String.valueOf(items.get(index).id);
        if (!set.remove(id)) set.add(id);
        app.prefs.edit().putStringSet("fav", set).apply();
        heart.setText(set.contains(id) ? "♥" : "♡");
        heart.setScaleX(1.7f);
        heart.setScaleY(1.7f);
        heart.animate().scaleX(1).scaleY(1).setDuration(300).start();
    }

    private void share() {
        Item item = items.get(index);
        Intent send = new Intent(Intent.ACTION_SEND).setType(item.video ? "video/*" : "image/*")
                .putExtra(Intent.EXTRA_STREAM, item.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        app.startActivity(Intent.createChooser(send, "اشتراک‌گذاری"));
    }

    private void info() {
        Item i = items.get(index);
        new AlertDialog.Builder(app).setTitle(i.name)
                .setMessage("تاریخ: " + MainActivity.date(i.date, "d MMMM yyyy HH:mm") + "\nآلبوم: " + i.album
                        + "\nابعاد: " + i.width + " × " + i.height
                        + "\nحجم: " + String.format("%.1f مگابایت", i.size / 1048576f))
                .setPositiveButton("باشه", null)
                .setNeutralButton(i.place == null ? null : "نقشه", (d, w) -> {
                    try {
                        app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:" + i.place + "?q=" + i.place)));
                    } catch (Exception e) {
                        // برنامه‌ی نقشه نصب نیست
                    }
                }).show();
    }

    private void gestures() {
        GestureDetector tap = new GestureDetector(app, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) { return true; }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                chrome(actions.getVisibility() != VISIBLE);
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                zoom = zoom > 1 ? 1 : 2.5f;
                image.animate().scaleX(zoom).scaleY(zoom).translationX(0).translationY(0).setDuration(220).start();
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (zoom > 1) {
                    image.setTranslationX(image.getTranslationX() - dx);
                    image.setTranslationY(image.getTranslationY() - dy);
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (zoom > 1 || a == null) return false;
                float dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
                if (dy > Math.abs(dx) && dy > app.dp(100)) app.closeViewer();
                else if (Math.abs(dx) > app.dp(60)) {
                    int next = index + (dx > 0 ? 1 : -1);
                    if (next >= 0 && next < items.size()) show(next, dx > 0 ? -1 : 1);
                }
                return true;
            }
        });
        ScaleGestureDetector pinch = new ScaleGestureDetector(app, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                zoom = Math.max(1, Math.min(5, zoom * d.getScaleFactor()));
                image.setScaleX(zoom);
                image.setScaleY(zoom);
                if (zoom == 1) {
                    image.setTranslationX(0);
                    image.setTranslationY(0);
                }
                return true;
            }
        });
        setOnTouchListener((View v, MotionEvent e) -> {
            pinch.onTouchEvent(e);
            if (!pinch.isInProgress()) tap.onTouchEvent(e);
            return true;
        });
    }

    void play() {
        slideshow = true;
        postDelayed(advance, 2500);
        chrome(false);
    }

    /** حس عمق: عکس با کج کردن گوشی کمی جابه‌جا می‌شود */
    private void depth() {
        if (tilt != null) {
            stopDepth();
            return;
        }
        SensorManager s = app.getSystemService(SensorManager.class);
        Sensor gravity = s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (gravity == null) return;
        image.setScaleX(1.18f);
        image.setScaleY(1.18f);
        tilt = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                image.setTranslationX(image.getTranslationX() * 0.85f + e.values[0] * app.dp(6) * 0.15f);
                image.setTranslationY(image.getTranslationY() * 0.85f - (e.values[1] - 6) * app.dp(6) * 0.15f);
            }

            public void onAccuracyChanged(Sensor sensor, int accuracy) { }
        };
        s.registerListener(tilt, gravity, SensorManager.SENSOR_DELAY_GAME);
    }

    private void stopDepth() {
        if (tilt == null) return;
        app.getSystemService(SensorManager.class).unregisterListener(tilt);
        tilt = null;
        image.setScaleX(1);
        image.setScaleY(1);
        image.setTranslationX(0);
        image.setTranslationY(0);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopDepth();
        super.onDetachedFromWindow();
    }

    void stop() {
        removeCallbacks(advance);
        video.stopPlayback();
    }
}
