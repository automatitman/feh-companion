package com.kaupa.fehcompanion;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Renders the transparent mildly-cartoonized Gen 1 / Gen 2 Escape Hybrid with real-time
 * factory paint color + selectable wheel swap, OR loads the user's own attached Escape photo.
 */
public final class VehicleRenderer {
    private static final String CUSTOM_FILE = "custom_car.jpg";

    public static File getCustomPhotoFile(Context ctx) {
        return new File(ctx.getApplicationContext().getFilesDir(), CUSTOM_FILE);
    }

    public static boolean hasCustomPhotoFile(Context ctx) {
        File f = getCustomPhotoFile(ctx);
        return f.exists() && f.length() > 100;
    }

    /** Saves a user-selected gallery image into app storage (scaled cleanly to <= 1280px JPEG). */
    public static boolean saveCustomPhotoFromUri(Context ctx, Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return false;
            Bitmap bmp = BitmapFactory.decodeStream(is);
            return saveScaledBitmap(ctx, bmp);
        } catch (Exception e) {
            return false;
        }
    }

    /** Saves raw uploaded image bytes (from Web UI file upload) into app storage. */
    public static boolean saveCustomPhotoBytes(Context ctx, byte[] data) {
        if (data == null || data.length < 100) return false;
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            return saveScaledBitmap(ctx, bmp);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean saveScaledBitmap(Context ctx, Bitmap bmp) throws Exception {
        if (bmp == null) return false;
        int w = bmp.getWidth(), h = bmp.getHeight();
        int maxDim = 1280;
        if (w > maxDim || h > maxDim) {
            float sc = Math.min((float) maxDim / w, (float) maxDim / h);
            Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
            bmp.recycle();
            bmp = scaled;
        }
        File out = getCustomPhotoFile(ctx);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, fos);
        }
        bmp.recycle();
        return true;
    }

    /** Renders the user's current Escape (either attached photo OR mildly-cartoonized model + paint + wheels). */
    public static Bitmap render(Context ctx, HudPrefs prefs) {
        if (prefs.isUsingCustomPhoto() && hasCustomPhotoFile(ctx)) {
            Bitmap custom = BitmapFactory.decodeFile(getCustomPhotoFile(ctx).getAbsolutePath());
            if (custom != null) return custom;
        }
        return renderCartoonModel(ctx, prefs.getGeneration(), prefs.getCarColorId(),
                prefs.getCarColorHex(), prefs.getWheelStyle());
    }

    private static boolean isPresetColor(String colorId) {
        if (colorId == null) return false;
        switch (colorId.toLowerCase(java.util.Locale.US)) {
            case "silver": case "black": case "white": case "grey":
            case "red": case "green": case "blue": case "gold":
                return true;
            default:
                return false;
        }
    }

    public static Bitmap renderCartoonModel(Context ctx, String gen, String colorId, String colorHex, String wheelStyle) {
        boolean isGen2 = HudPrefs.GEN_2.equals(gen);
        String prefix = isGen2 ? "gen2" : "gen1";
        boolean usePreset = isPresetColor(colorId);
        String carAsset = usePreset
                ? (prefix + "_" + colorId.toLowerCase(java.util.Locale.US) + ".webp")
                : (prefix + "_silver.webp");
        String maskAsset = prefix + "_mask.png";

        Bitmap base = loadAssetBitmap(ctx, carAsset);
        if (base == null) base = loadAssetBitmap(ctx, prefix + "_silver.webp");
        if (base == null) return null;
        int w = base.getWidth(), h = base.getHeight();

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawBitmap(base, 0, 0, null);

        // 1. Only apply live mask tint when the user picks an arbitrary custom hex color
        if (!usePreset) {
            Bitmap mask = loadAssetBitmap(ctx, maskAsset);
            if (mask != null) {
                int tintColor;
                try { tintColor = Color.parseColor(colorHex); }
                catch (Exception e) { tintColor = Color.parseColor("#cfd6df"); }

                Bitmap painted = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas pc = new Canvas(painted);

                Paint pMul = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                pMul.setColorFilter(new PorterDuffColorFilter(tintColor, PorterDuff.Mode.MULTIPLY));
                pc.drawBitmap(base, 0, 0, pMul);

                Paint pSpec = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                pSpec.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
                pSpec.setAlpha(58);
                pc.drawBitmap(base, 0, 0, pSpec);

                Paint pClip = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                pClip.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
                pc.drawBitmap(mask, null, new RectF(0, 0, w, h), pClip);

                c.drawBitmap(painted, 0, 0, null);
                painted.recycle();
                mask.recycle();
            }
        }

        // 2. Selectable Wheel Swap overlay onto exact 3/4 rim ellipses
        if (wheelStyle != null && !"oem".equalsIgnoreCase(wheelStyle)) {
            Bitmap rim = loadAssetBitmap(ctx, "wheel_" + wheelStyle + ".png");
            if (rim != null) {
                float[][] rims = isGen2 ? VehicleCatalog.GEN2_RIMS : VehicleCatalog.GEN1_RIMS;
                Paint pWheel = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                for (float[] r : rims) {
                    float cx = r[0] * w, cy = r[1] * h, rx = r[2] * w, ry = r[3] * h;
                    RectF dst = new RectF(cx - rx, cy - ry, cx + rx, cy + ry);
                    c.drawBitmap(rim, null, dst, pWheel);
                }
                rim.recycle();
            }
        }

        base.recycle();
        return out;
    }

    private static Bitmap loadAssetBitmap(Context ctx, String name) {
        try (InputStream is = ctx.getAssets().open(name)) {
            return BitmapFactory.decodeStream(is);
        } catch (Exception e) {
            return null;
        }
    }
}
