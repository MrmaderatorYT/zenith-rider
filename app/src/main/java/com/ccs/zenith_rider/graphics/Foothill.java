package com.ccs.zenith_rider.graphics;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import com.ccs.zenith_rider.physics.FastRandom;

/** One wooded ridge. The treeline and hills scroll together as a single silhouette. */
final class Foothill {
    private final Path outline = new Path();
    private final int layer;
    private final float base;
    private final float treeHeight;
    private final float spacing;
    private float origin, end, baseY, bottom;
    private int seed = -1;
    private float offset;

    Foothill(int layer, float base, float treeHeight, float spacing) {
        this.layer = layer;
        this.base = base;
        this.treeHeight = treeHeight;
        this.spacing = spacing;
    }

    private static float tri(float u) {
        float f = u - (float) Math.floor(u);
        return 1f - Math.abs(2f * f - 1f);
    }

    /** Ground at screen x, before the trees are added. */
    float ground(float x) {
        float wx = x + offset;
        switch (layer) {
            case 2:
                return baseY - 96f * tri(wx * 0.0019f + 0.6f) - 46f * (float) Math.sin(wx * 0.0043f)
                        - 14f * tri(wx * 0.0127f);
            case 3:
                return baseY - 60f * (float) Math.sin(wx * 0.0026f) - 34f * (float) Math.sin(wx * 0.0063f + 1.1f)
                        - 12f * (float) Math.sin(wx * 0.015f + 0.4f);
            default:
                return baseY - 46f * (float) Math.sin(wx * 0.0021f + 2f) - 26f * (float) Math.sin(wx * 0.0057f + 0.3f)
                        - 8f * (float) Math.sin(wx * 0.019f);
        }
    }

    /** Keep a short stretch beyond the viewport so most frames only translate the path. */
    float prepare(float width, float height, float shift, int scenerySeed) {
        offset = shift;
        if (seed == scenerySeed && baseY == base * height && offset >= origin + spacing
                && offset + width <= end - spacing) {
            return bottom;
        }
        seed = scenerySeed;
        baseY = base * height;
        int first = (int) Math.floor(offset / spacing) - 2;
        int last = (int) Math.ceil((offset + width + 360f) / spacing);
        origin = first * spacing;
        end = last * spacing;
        bottom = 0f;
        outline.rewind();
        outline.moveTo(-spacing, height);
        for (int i = first; i <= last; i++) {
            float x = i * spacing - origin;
            float y = ground(i * spacing - offset);
            bottom = Math.max(bottom, y + 3f);
            int q = i + layer * 167 + seed;
            float patch = FastRandom.hash((q >> 4) * 31);
            float u = FastRandom.hash(q * 17 + 3);
            if (u + patch < 0.64f) {
                outline.lineTo(x, y);
                continue;
            }
            float h = treeHeight * (0.15f + 0.85f * patch * FastRandom.hash(q + 11));
            float half = Math.min(spacing * 0.67f, h * (0.13f + 0.11f * u));
            float tip = x + spacing * (FastRandom.hash(q * 5) - 0.58f) * 0.54f;
            outline.lineTo(x - half, y + 1f);
            if (h > 18f) {
                outline.lineTo(x - half * 0.28f, y - h * 0.44f);
                outline.lineTo(x - half * 0.78f, y - h * 0.25f);
            }
            outline.lineTo(tip, y - h);
            if (h > 18f) {
                outline.lineTo(x + half * 0.71f, y - h * 0.37f);
                outline.lineTo(x + half * 0.27f, y - h * 0.53f);
            }
            outline.lineTo(x + half, y + 1f);
        }
        outline.lineTo(end - origin + spacing, height);
        outline.close();
        return bottom;
    }

    void draw(Canvas c, Paint fill, int color) {
        c.save();
        c.translate(origin - offset, 0f);
        fill.setColor(color);
        c.drawPath(outline, fill);
        c.restore();
    }
}
