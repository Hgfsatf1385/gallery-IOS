package com.example.negar;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.media.ExifInterface;
import android.media.FaceDetector;
import android.provider.MediaStore;
import android.util.Size;
import java.io.InputStream;
import java.util.*;

/** تشخیص وجود چهره و خواندن مکان عکس؛ همه روی خود گوشی */
class Scanner {
    static void scan(ContentResolver resolver, List<Item> items, List<Item> faces, Map<String, List<Item>> places) {
        for (int n = items.size() - 1; n >= Math.max(0, items.size() - 300); n--) {
            Item i = items.get(n);
            if (i.video) continue;
            try {
                Bitmap t = resolver.loadThumbnail(i.uri, new Size(480, 480), null);
                Bitmap b = t.copy(Bitmap.Config.RGB_565, false);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth() & ~1, b.getHeight());
                if (new FaceDetector(b.getWidth(), b.getHeight(), 1).findFaces(b, new FaceDetector.Face[1]) > 0) faces.add(0, i);
            } catch (Exception ignored) {
                // عکس خوانده نشد
            }
            try (InputStream in = resolver.openInputStream(MediaStore.setRequireOriginal(i.uri))) {
                float[] at = new float[2];
                if (new ExifInterface(in).getLatLong(at)) {
                    i.place = at[0] + "," + at[1];
                    String key = String.format(Locale.US, "📍 %.1f, %.1f", at[0], at[1]);
                    places.computeIfAbsent(key, k -> new ArrayList<>()).add(0, i);
                }
            } catch (Exception ignored) {
                // بدون مجوز مکان یا بدون اطلاعات مکان
            }
        }
    }
}
