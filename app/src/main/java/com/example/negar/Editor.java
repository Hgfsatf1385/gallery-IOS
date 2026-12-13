package com.example.negar;

import android.content.ContentValues;
import android.graphics.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.*;
import android.widget.*;
import java.io.OutputStream;

/** ویرایش: چرخش، برش، فیلتر، نور، کنتراست و پاک‌کن ساده. خروجی همیشه یک کپی است. */
class Editor extends FrameLayout {
    private final MainActivity app;
    private final Uri source;
    private Bitmap bitmap;
    private int filter = 0, tool = 0; // 1 برش، 2 پاک‌کن
    private float light = 0, contrast = 1;
    private final Canvas2 canvas;

    Editor(MainActivity app, Uri source) {
        super(app);
        this.app = app;
        this.source = source;
        setBackgroundColor(Color.BLACK);
        setClickable(true);
        canvas = new Canvas2();
        LayoutParams lp = new LayoutParams(-1, -1);
        lp.bottomMargin = app.dp(130);
        lp.topMargin = app.dp(20);
        addView(canvas, lp);
        LinearLayout tools = new LinearLayout(app);
        button(tools, "چرخش", () -> {
            Matrix m = new Matrix();
            m.postRotate(90);
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), m, true);
        });
        button(tools, "برش (بکش)", () -> tool = 1);
        button(tools, "پاک‌کن", () -> tool = 2);
        button(tools, "فیلتر", () -> filter = (filter + 1) % 4);
        button(tools, "نور +", () -> light += 15);
        button(tools, "نور −", () -> light -= 15);
        button(tools, "کنتراست +", () -> contrast += 0.1f);
        button(tools, "کنتراست −", () -> contrast -= 0.1f);
        button(tools, "از اول", this::load);
        button(tools, "ذخیره", this::save);
        button(tools, "لغو", app::closeEditor);
        HorizontalScrollView scroll = new HorizontalScrollView(app);
        scroll.addView(tools);
        scroll.setBackground(app.glass(28));
        LayoutParams bottom = new LayoutParams(-1, -2, Gravity.BOTTOM);
        bottom.setMargins(app.dp(10), 0, app.dp(10), app.dp(56));
        addView(scroll, bottom);
        load();
    }

    private void button(LinearLayout row, String label, Runnable action) {
        TextView t = app.text(label, 15, MainActivity.BLUE);
        t.setPadding(app.dp(14), app.dp(14), app.dp(14), app.dp(14));
        t.setOnClickListener(v -> {
            if (bitmap == null) return;
            action.run();
            canvas.invalidate();
        });
        row.addView(t);
    }

    private void load() {
        try {
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(app.getContentResolver(), source), (d, info, s) -> {
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                d.setMutableRequired(true);
                int max = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
                d.setTargetSampleSize(Math.max(1, (int) Math.ceil(max / 2000f)));
            });
        } catch (Exception e) {
            Toast.makeText(app, "باز نشد", Toast.LENGTH_SHORT).show();
        }
        filter = tool = 0;
        light = 0;
        contrast = 1;
    }

    private Paint paint() {
        ColorMatrix m = new ColorMatrix();
        if (filter == 1) m.setSaturation(0);
        if (filter == 2) {
            m.setSaturation(0);
            ColorMatrix warm = new ColorMatrix();
            warm.setScale(1.15f, 1f, 0.8f, 1);
            m.postConcat(warm);
        }
        if (filter == 3) m.setSaturation(1.6f);
        float c = contrast, b = light + 128 * (1 - c);
        m.postConcat(new ColorMatrix(new float[]{c, 0, 0, 0, b, 0, c, 0, 0, b, 0, 0, c, 0, b, 0, 0, 0, 1, 0}));
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(m));
        return p;
    }

    private void save() {
        Bitmap out = Bitmap.createBitmap(bitmap.getWidth(), bitmap.getHeight(), Bitmap.Config.ARGB_8888);
        new Canvas(out).drawBitmap(bitmap, 0, 0, paint());
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, "edit_" + System.currentTimeMillis() + ".jpg");
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Negarkhaneh");
        Uri target = app.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        try (OutputStream s = app.getContentResolver().openOutputStream(target)) {
            out.compress(Bitmap.CompressFormat.JPEG, 95, s);
            Toast.makeText(app, "یک کپی ذخیره شد", Toast.LENGTH_SHORT).show();
            app.closeEditor();
        } catch (Exception e) {
            Toast.makeText(app, "ذخیره نشد", Toast.LENGTH_SHORT).show();
        }
    }

    private class Canvas2 extends View {
        private final RectF area = new RectF();
        private final Path stroke = new Path();
        private final Rect mask = new Rect();
        private float x0, y0, x1, y1;
        private boolean dragging;

        Canvas2() { super(app); }

        @Override
        protected void onDraw(Canvas c) {
            if (bitmap == null) return;
            float s = Math.min((float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
            float w = bitmap.getWidth() * s, h = bitmap.getHeight() * s;
            area.set((getWidth() - w) / 2, (getHeight() - h) / 2, (getWidth() + w) / 2, (getHeight() + h) / 2);
            c.drawBitmap(bitmap, null, area, paint());
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setColor(Color.YELLOW);
            p.setStrokeWidth(app.dp(2));
            if (dragging && tool == 1) c.drawRect(Math.min(x0, x1), Math.min(y0, y1), Math.max(x0, x1), Math.max(y0, y1), p);
            if (dragging && tool == 2) {
                p.setStrokeWidth(app.dp(28));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setColor(0x88FF3B30);
                c.drawPath(stroke, p);
            }
        }

        private int bx(float x) {
            return (int) Math.max(0, Math.min(bitmap.getWidth(), (x - area.left) * bitmap.getWidth() / area.width()));
        }

        private int by(float y) {
            return (int) Math.max(0, Math.min(bitmap.getHeight(), (y - area.top) * bitmap.getHeight() / area.height()));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (bitmap == null || tool == 0) return true;
            float x = e.getX(), y = e.getY();
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                dragging = true;
                x0 = x;
                y0 = y;
                stroke.reset();
                stroke.moveTo(x, y);
                mask.set(bx(x), by(y), bx(x) + 1, by(y) + 1);
            }
            x1 = x;
            y1 = y;
            stroke.lineTo(x, y);
            mask.union(bx(x), by(y));
            if (e.getAction() == MotionEvent.ACTION_UP) {
                dragging = false;
                if (tool == 1) crop();
                else erase();
                tool = 0;
            }
            invalidate();
            return true;
        }

        private void crop() {
            int l = bx(Math.min(x0, x1)), t = by(Math.min(y0, y1));
            int w = bx(Math.max(x0, x1)) - l, h = by(Math.max(y0, y1)) - t;
            if (w > 20 && h > 20) bitmap = Bitmap.createBitmap(bitmap, l, t, w, h).copy(Bitmap.Config.ARGB_8888, true);
        }

        /** ناحیه‌ی رنگ‌شده را با میانگین رنگ‌های اطرافش پر می‌کند */
        private void erase() {
            int r = (int) (app.dp(14) * bitmap.getWidth() / area.width()) + 1;
            Rect box = new Rect(mask.left - r - 1, mask.top - r - 1, mask.right + r + 1, mask.bottom + r + 1);
            if (!box.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
            int w = box.width(), h = box.height();
            if (w * h > 400000) {
                Toast.makeText(app, "ناحیه‌ی کوچک‌تری را انتخاب کن", Toast.LENGTH_SHORT).show();
                return;
            }
            Bitmap hole = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(hole);
            float s = bitmap.getWidth() / area.width();
            c.translate(-box.left, -box.top);
            c.scale(s, s);
            c.translate(-area.left, -area.top);
            Paint p = new Paint();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(app.dp(28));
            c.drawPath(stroke, p);
            int[] m = new int[w * h], px = new int[w * h];
            hole.getPixels(m, 0, w, 0, 0, w, h);
            bitmap.getPixels(px, 0, w, box.left, box.top, w, h);
            for (int pass = 0; pass < 80; pass++) {
                for (int k = 0; k < w * h; k++) {
                    int i = pass % 2 == 0 ? k : w * h - 1 - k;
                    int x = i % w, y = i / w;
                    if ((m[i] >>> 24) == 0 || x == 0 || y == 0 || x == w - 1 || y == h - 1) continue;
                    int a = px[i - 1], b = px[i + 1], d = px[i - w], f = px[i + w];
                    px[i] = Color.rgb((Color.red(a) + Color.red(b) + Color.red(d) + Color.red(f)) / 4,
                            (Color.green(a) + Color.green(b) + Color.green(d) + Color.green(f)) / 4,
                            (Color.blue(a) + Color.blue(b) + Color.blue(d) + Color.blue(f)) / 4);
                }
            }
            bitmap.setPixels(px, 0, w, box.left, box.top, w, h);
        }
    }
}
