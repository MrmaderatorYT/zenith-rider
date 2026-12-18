package com.ccs.zenith_rider.graphics;

import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.ccs.zenith_rider.model.Player;
import com.ccs.zenith_rider.model.WorldObjects;
import com.ccs.zenith_rider.physics.FastRandom;
import com.ccs.zenith_rider.physics.TerrainGenerator;
import com.ccs.zenith_rider.ui.Strings;
import com.ccs.zenith_rider.ui.TextBuf;

/**
 * Draws the whole world procedurally with Canvas primitives - there is not a single bitmap asset.
 *
 * The picture is built for atmosphere. Back to front: sky gradient, stars and aurora, the sun or
 * the moon with a wide soft glow, wind-swept clouds, then five ridges that grow darker towards
 * the viewer with a band of mist between every two of them (aerial perspective), ancient
 * structures whose lanterns come on at dusk, the weather (cloud grading, fog, snow, rain,
 * lightning), the gameplay slope with its groves, landmarks, rope lines, crystals, orbs and the rider,
 * and finally dark foreground firs. A handful of Paths, one Matrix and a few Paints are reused
 * for everything; nothing is allocated while drawing.
 */
public final class ProceduralRenderer {

    /** Screen anchor of the camera focus point, as fractions of the virtual screen. */
    public static final float ANCHOR_X = 0.30f;
    public static final float ANCHOR_Y = 0.60f;

    private static final int STAR_GROUPS = 3;
    private static final int STARS_PER_GROUP = 44;
    private static final int CLOUDS = 7;
    private static final int PRECIP = 150;
    private static final int FOG_PUFFS = 6;
    private static final int MOTES = 16;
    private static final float TERRAIN_STEP = 20f;
    private static final float PI = 3.1415927f;

    /** Sun and moon elevation over the day cycle as (time, elevation) pairs; 1 is the zenith. */
    private static final float[] SUN_KEYS = {
            -0.6f, -0.30f, 0f, 0.10f, 1f, 1.00f, 2f, 0.50f, 3f, 0.07f, 3.5f, -0.30f};
    private static final float[] MOON_KEYS = {
            3.6f, -0.20f, 4.3f, 0.45f, 5f, 0.95f, 5.7f, 0.45f, 6.2f, -0.20f};

    private final MountainRange peaks = new MountainRange(true);
    private final MountainRange massif = new MountainRange(false);
    private final Foothill foothills = new Foothill(2, 0.665f, 16f, 5f);
    private final Foothill woods = new Foothill(3, 0.695f, 34f, 7f);
    private final Foothill valley = new Foothill(4, 0.805f, 69f, 11f);
    private final EnvironmentPalette env;
    private final WeatherSystem weather;
    private final TerrainGenerator terrain;
    private final WorldObjects objs;
    private final ParticlePool particles;
    private final Player player;
    private final Strings strings;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shaderPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint powder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path rimLow = new Path();
    private final Path rimMid = new Path();
    private final Path rimHigh = new Path();
    private final Path moonPath = new Path();
    private final Path treeShadows = new Path();
    private final Path snowSurface = new Path();
    private final Path drift = new Path();
    private final Path bank = new Path();
    private final FirSilhouette[] firs = new FirSilhouette[12];
    private final Matrix matrix = new Matrix();
    private final TextBuf buf = new TextBuf();

    private final float[] starPts = new float[STAR_GROUPS * STARS_PER_GROUP * 2];
    private final float[] cloudX = new float[CLOUDS];
    private final float[] cloudY = new float[CLOUDS];
    private final float[] cloudScale = new float[CLOUDS];
    private final float[] cloudSpeed = new float[CLOUDS];
    /** Seeds for the stateless precipitation, fog and firefly animations. */
    private final float[] seedX = new float[PRECIP];
    private final float[] seedY = new float[PRECIP];
    private final float[] seedA = new float[PRECIP];
    private final float[] precipitation = new float[PRECIP * 4];

    private float vw, vh;
    // Sun, moon and the light they cast; recomputed at the start of every frame.
    private float sunX, sunY, sunElev, sunVis;
    private float moonX, moonY, moonVis;
    private float lightX, lightY = -1f, lightPower = 1f;

    public ProceduralRenderer(EnvironmentPalette env, WeatherSystem weather, TerrainGenerator terrain,
                              WorldObjects objs, ParticlePool particles, Player player, Strings strings) {
        this.env = env;
        this.weather = weather;
        this.terrain = terrain;
        this.objs = objs;
        this.particles = particles;
        this.player = player;
        this.strings = strings;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        shaderPaint.setStyle(Paint.Style.FILL);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < firs.length; i++) {
            firs[i] = new FirSilhouette(37197 + i * 2311);
        }
    }

    /** Prepares size dependent data. Called once per surface resize, never per frame. */
    public void build(float width, float height) {
        vw = width;
        vh = height;
        powder.setShader(env.powder);
        FastRandom r = new FastRandom(90210);
        for (int i = 0; i < STAR_GROUPS * STARS_PER_GROUP; i++) {
            starPts[i * 2] = r.range(0f, width);
            starPts[i * 2 + 1] = r.range(0f, height * 0.60f);
        }
        for (int i = 0; i < CLOUDS; i++) {
            cloudX[i] = (i + r.nextFloat() * 0.7f) / CLOUDS;
            cloudY[i] = height * r.range(0.045f, 0.35f);
            cloudScale[i] = r.range(0.50f, 1.45f);
            cloudSpeed[i] = r.range(3f, 9f);
        }
        for (int i = 0; i < PRECIP; i++) {
            seedX[i] = r.nextFloat();
            seedY[i] = r.nextFloat();
            seedA[i] = r.nextFloat();
        }
        // Crescent moon: a disc with an offset disc cut out of it, built once.
        Path cut = new Path();
        moonPath.rewind();
        moonPath.addCircle(0f, 0f, 22f, Path.Direction.CW);
        cut.addCircle(9f, -6f, 19f, Path.Direction.CW);
        moonPath.op(cut, Path.Op.DIFFERENCE);
    }

    // ------------------------------------------------------------------ small helpers

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float keyLerp(float t, float[] keys) {
        if (t <= keys[0]) {
            return keys[1];
        }
        for (int i = 0; i + 3 < keys.length; i += 2) {
            if (t <= keys[i + 2]) {
                float u = (t - keys[i]) / (keys[i + 2] - keys[i]);
                return keys[i + 1] + (keys[i + 3] - keys[i + 1]) * u;
            }
        }
        return keys[keys.length - 1];
    }

    /** Where the sun and the moon are, and which way their light falls on the slope. */
    private void updateCelestial() {
        final float t = env.cycle;
        final float ts = t > 4.6f ? t - EnvironmentPalette.PHASES : t;
        sunElev = keyLerp(ts, SUN_KEYS);
        sunX = vw * (0.16f + 0.68f * clamp01((ts + 0.6f) / 4.1f));
        sunY = vh * (0.355f - 0.235f * sunElev);
        sunVis = clamp01((sunElev + 0.12f) / 0.2f);

        final float tm = t < 1.5f ? t + EnvironmentPalette.PHASES : t;
        final float moonElev = keyLerp(tm, MOON_KEYS);
        moonX = vw * (0.24f + 0.54f * clamp01((tm - 3.6f) / 2.6f));
        moonY = vh * (0.46f - 0.34f * moonElev);
        moonVis = clamp01((moonElev + 0.05f) / 0.2f);

        float bodyX;
        float elev;
        if (sunVis > 0.05f) {
            bodyX = sunX;
            elev = sunElev;
            lightPower = 0.45f + 0.55f * sunVis;
        } else if (moonVis > 0.05f) {
            bodyX = moonX;
            elev = moonElev;
            lightPower = 0.30f + 0.30f * moonVis;
        } else {
            bodyX = vw * ANCHOR_X;
            elev = 1f;
            lightPower = 0.32f;
        }
        float lx = (bodyX / vw - 0.5f) * 3.2f;
        float ly = -(0.30f + 0.9f * (elev > 0f ? elev : 0f));
        float len = (float) Math.sqrt(lx * lx + ly * ly);
        lightX = lx / len;
        lightY = ly / len;
        lightPower *= 1f - 0.5f * weather.cloud;
    }

    private void drawGlow(Canvas c, Shader shader, float x, float y, float radius, float alpha) {
        if (alpha <= 0.004f) {
            return;
        }
        shaderPaint.setColor(0xFFFFFFFF);
        shaderPaint.setShader(shader);
        shaderPaint.setAlpha((int) (alpha > 1f ? 255f : alpha * 255f));
        c.save();
        c.translate(x, y);
        c.scale(radius, radius);
        c.drawCircle(0f, 0f, 1f, shaderPaint);
        c.restore();
        shaderPaint.setShader(null);
    }

    /**
     * A band of mist: transparent at {@code top}, the full haze colour {@code height} lower and
     * all the way down from there. Drawn after each ridge so the next one rises out of it.
     */
    private void mist(Canvas c, float top, float height, float alpha) {
        mist(c, top, height, alpha, 0f, vw, vh);
    }

    private void mist(Canvas c, float top, float height, float alpha, float left, float right, float bottom) {
        if (alpha <= 0.004f) {
            return;
        }
        if (alpha > 1f) {
            alpha = 1f;
        }
        final float reach = (bottom - top) / height + 0.1f;
        shaderPaint.setColor(0xFFFFFFFF);
        c.save();
        c.translate(0f, top);
        c.scale(1f, height);
        shaderPaint.setShader(env.mist[env.phaseA]);
        shaderPaint.setAlpha((int) (alpha * (1f - env.blend) * 255f));
        c.drawRect(left, 0f, right, reach, shaderPaint);
        if (env.blend > 0.004f) {
            shaderPaint.setShader(env.mist[env.phaseB]);
            shaderPaint.setAlpha((int) (alpha * env.blend * 255f));
            c.drawRect(left, 0f, right, reach, shaderPaint);
        }
        c.restore();
        shaderPaint.setShader(null);
    }

    // ------------------------------------------------------------------ frame

    public void draw(Canvas c, float camX, float camY, float zoom, float alpha, float stepDt,
                     float time, float flowGlow, boolean shield, float speedFx) {
        updateCelestial();
        final float clearSky = clamp01(1f - weather.cloud * 1.25f);

        final float left = camX - vw * ANCHOR_X / zoom - 60f;
        final float right = camX + vw * (1f - ANCHOR_X) / zoom + 60f;
        final float top = camY - vh * ANCHOR_Y / zoom - 60f;
        final float bottom = camY + vh * (1f - ANCHOR_Y) / zoom + 60f;
        float lowestSnow = prepareTerrain(camX, camY, left, right, bottom);
        clipBehind(c, vh * ANCHOR_Y + lowestSnow * zoom + 3f);
        final int seed = terrain.scenerySeed;
        final float wooded = camX * 0.115f + FastRandom.hash(seed + 411) * 6000f;
        final float near = camX * 0.198f + FastRandom.hash(seed + 548) * 6000f;
        // Each opaque ridge hides everything below its lowest pass. Clip the farther layers
        // to that line, then undo one clip at a time as we move towards the camera.
        clipBehind(c, valley.prepare(vw, vh, near, seed));
        clipBehind(c, woods.prepare(vw, vh, wooded, seed));
        clipBehind(c, foothills.prepare(vw, vh, camX * 0.062f + FastRandom.hash(seed + 274) * 6000f, seed));
        clipBehind(c, massif.prepare(vw, vh, camX * 0.034f + FastRandom.hash(seed + 137) * 6000f, seed + 911));
        clipBehind(c, peaks.prepare(vw, vh, camX * 0.014f + FastRandom.hash(seed) * 6000f, seed));

        drawSky(c);
        if (env.night * clearSky > 0.01f) {
            drawStars(c, time, clearSky);
            drawAurora(c, time, clearSky);
            if (env.night > 0.5f) {
                drawShootingStar(c, time, clearSky);
            }
        }
        drawSun(c);
        drawMoon(c);
        drawClouds(c, camX, time);
        c.restore();

        final int far = env.color[EnvironmentPalette.FAR];
        final int mid = env.color[EnvironmentPalette.MID];
        final float veil = 0.25f * weather.fog + 0.10f * weather.cloud;
        final int skyBehind = gradeLikeSky(EnvironmentPalette.lerpColor(
                env.color[EnvironmentPalette.SKY_MID], env.color[EnvironmentPalette.SKY_BOTTOM], 0.55f));
        final int ice = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.RIM], skyBehind, 0.23f);
        peaks.draw(c, fill, EnvironmentPalette.lerpColor(skyBehind, far, 0.72f), ice, lightX, lightPower);
        mist(c, vh * 0.26f, vh * 0.26f, 0.59f + veil);
        c.restore();
        massif.draw(c, fill, EnvironmentPalette.lerpColor(far, mid, 0.12f), ice, lightX, lightPower);
        mist(c, vh * 0.38f, vh * 0.26f, 0.64f + veil);
        drawSunBloom(c);
        drawBirds(c, camX, time);
        c.restore();
        foothills.draw(c, fill, EnvironmentPalette.lerpColor(far, mid, 0.43f));
        mist(c, vh * 0.46f, vh * 0.23f, 0.63f + veil);
        c.restore();
        final int hills = EnvironmentPalette.lerpColor(far, mid, 0.76f);
        woods.draw(c, fill, hills);
        drawRidgeLandmarks(c, woods, wooded, hills, 750f, 0.44f, time);
        mist(c, vh * 0.51f, vh * 0.24f, 0.58f + veil);
        c.restore();
        valley.draw(c, fill, mid);
        drawRidgeLandmarks(c, valley, near, mid, 1050f, 0.72f, time);
        mist(c, vh * 0.63f, vh * 0.235f, 0.51f + veil);

        // ---- weather behind the slope ----
        drawBackGrade(c);
        drawLightning(c);
        drawFog(c, camX, time, false);
        drawPrecipitation(c, camX, time, false);
        drawMotes(c, camX, time, clearSky);
        c.restore();

        // ---- the slope and everything on it ----
        final float px = player.prevX + (player.x - player.prevX) * alpha;
        final float py = player.prevY + (player.y - player.prevY) * alpha;
        final float pa = player.prevAngle + (player.angle - player.prevAngle) * alpha;
        final float wing = player.prevWingOpen + (player.wingOpen - player.prevWingOpen) * alpha;


        c.save();
        c.translate(vw * ANCHOR_X, vh * ANCHOR_Y);
        c.scale(zoom, zoom);
        drawUpdrafts(c, camX, camY, left, right, top, bottom, time);
        treeShadows.rewind();
        drawGroves(c, camX, camY, left, right, time, true);
        drawLandmarks(c, camX, camY, left, right, time);
        drawGroves(c, camX, camY, left, right, time, false);
        drawCrystals(c, camX, camY, left, right, time);
        drawTerrain(c, camX, camY, left, right, bottom);
        drawChasmMist(c, camX, camY, left, right, bottom);
        drawSurfaceDetails(c, camX, camY, left, right, time);
        drawBoardShadow(c, px, py, camX, camY);
        drawRamps(c, camX, camY, left, right, time);
        drawRails(c, camX, camY, left, right, time);
        drawOrbs(c, camX, camY, left, right, time);
        drawTrail(c, camX, camY, flowGlow);
        drawScarf(c, camX, camY, alpha);
        if (player.boardLoose) {
            drawLooseBoard(c, camX, camY);
        }
        drawPlayer(c, px - camX, py - camY, pa, wing, flowGlow, shield, time);
        particles.draw(c, fill, stroke, powder, camX, camY, left, right, alpha * stepDt);
        drawPopups(c, camX, camY, zoom);
        c.restore();

        // ---- in front of the slope ----
        drawForeground(c, camX, camY, zoom, time);
        drawFog(c, camX, time, true);
        drawPrecipitation(c, camX, time, true);
        drawFrontGrade(c);
        if (speedFx > 0.02f) {
            drawSpeedLines(c, time, speedFx);
        }
        if (flowGlow > 0.01f) {
            fill.setColor(EnvironmentPalette.withAlpha(0xFFFFD86B, (int) (20f * flowGlow)));
            c.drawRect(0f, 0f, vw, vh, fill);
        }
    }

    // ------------------------------------------------------------------ sky

    private void drawSky(Canvas c) {
        shaderPaint.setColor(0xFFFFFFFF);
        shaderPaint.setShader(env.sky[env.phaseA]);
        c.drawRect(0f, 0f, vw, vh, shaderPaint);
        if (env.blend > 0.004f) {
            shaderPaint.setShader(env.sky[env.phaseB]);
            shaderPaint.setAlpha((int) (env.blend * 255f));
            c.drawRect(0f, 0f, vw, vh, shaderPaint);
        }
        shaderPaint.setShader(null);
        weatherTint(c, Math.min(0.8f, 0.52f * weather.cloud + 0.20f * weather.fog),
                0xFF12162A, 0.38f * weather.storm);
    }

    // Compose the two translucent colours before submitting a fullscreen pass.
    private void weatherTint(Canvas c, float grey, int tint, float amount) {
        float opacity = amount + grey * (1f - amount);
        if (opacity < 0.004f) {
            return;
        }
        int color = EnvironmentPalette.lerpColor(env.overcast, tint, amount / opacity);
        fill.setColor(EnvironmentPalette.withAlpha(color, (int) (255f * opacity)));
        c.drawRect(0f, 0f, vw, vh, fill);
    }

    /** Applies to a solid colour the grading that {@link #drawSky} lays over the sky gradient. */
    private int gradeLikeSky(int color) {
        float grey = 0.52f * weather.cloud + 0.20f * weather.fog;
        int out = EnvironmentPalette.lerpColor(color, env.overcast, grey > 0.8f ? 0.8f : grey);
        return EnvironmentPalette.lerpColor(out, 0xFF12162A, 0.38f * weather.storm);
    }

    private void drawStars(Canvas c, float time, float clearSky) {
        for (int g = 0; g < STAR_GROUPS; g++) {
            float twinkle = 0.55f + 0.45f * (float) Math.sin(time * (1.3f + g * 0.9f) + g * 2.1f);
            stroke.setStrokeWidth(1.2f + g * 0.64f);
            stroke.setColor(EnvironmentPalette.withAlpha(0xFFFFFFFF,
                    (int) (env.night * clearSky * twinkle * 230f)));
            c.drawPoints(starPts, g * STARS_PER_GROUP * 2, STARS_PER_GROUP * 2, stroke);
        }
    }

    private void drawAurora(Canvas c, float time, float clearSky) {
        float strength = clamp01((env.night - 0.45f) / 0.55f) * clearSky;
        if (strength < 0.02f) {
            return;
        }
        shaderPaint.setColor(0xFFFFFFFF);
        shaderPaint.setShader(env.aurora);
        // Several close folds share a lower edge. The glow above them fades into the stars.
        for (int band = 0; band < 4; band++) {
            path.rewind();
            path.moveTo(-30f, 0f);
            for (float x = -30f; x <= vw + 30f; x += 24f) {
                float fold = (float) Math.sin(x * 0.010f - time * 0.28f);
                float y = vh * 0.18f + 44f * (float) Math.sin(x * 0.0042f + time * 0.18f)
                        + 24f * fold + (band - 1f) * (14f + 7f * fold)
                        + 5f * (float) Math.sin(x * 0.025f + time * 0.46f + band * 0.25f);
                path.lineTo(x, y);
            }
            path.lineTo(vw + 30f, 0f);
            path.close();
            shaderPaint.setAlpha((int) (strength * (band == 1 ? 58f : 28f)));
            c.drawPath(path, shaderPaint);
        }
        shaderPaint.setShader(null);
    }

    private void drawShootingStar(Canvas c, float time, float clearSky) {
        float t = time / 9f;
        int n = (int) t;
        float u = (t - n) / 0.1f;
        if (u >= 1f) {
            return;
        }
        float sx = vw * (0.25f + 0.6f * FastRandom.hash(n * 3 + 1));
        float sy = vh * (0.06f + 0.22f * FastRandom.hash(n * 5 + 2));
        float hx = sx - 420f * u;
        float hy = sy + 170f * u;
        float fadeK = (u < 0.2f ? u / 0.2f : (1f - u) / 0.8f) * env.night * clearSky;
        stroke.setStrokeWidth(2.6f);
        stroke.setColor(EnvironmentPalette.withAlpha(0xFFFFFFFF, (int) (fadeK * 230f)));
        c.drawLine(hx, hy, hx + 80f, hy - 32f, stroke);
        stroke.setColor(EnvironmentPalette.withAlpha(0xFFFFFFFF, (int) (fadeK * 90f)));
        c.drawLine(hx + 80f, hy - 32f, hx + 190f, hy - 77f, stroke);
    }

    /** A soft solar disc. At low elevations the mountains occult it before the glow fades. */
    private void drawSun(Canvas c) {
        if (sunVis <= 0.01f) {
            return;
        }
        final float clear = 1f - 0.85f * weather.cloud;
        final float a = sunVis * clear;
        final float r = vh * 0.80f;
        drawGlow(c, env.halo[env.phaseA], sunX, sunY, r, a * (1f - env.blend));
        drawGlow(c, env.halo[env.phaseB], sunX, sunY, r, a * env.blend);

        float disc = clamp01(sunVis * 1.2f) * (0.10f + 0.90f * clear);
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.SUN], (int) (255f * disc)));
        c.drawCircle(sunX, sunY, 21f + 16f * (1f - clamp01(sunElev)), fill);
    }

    /** Second, fainter pass of the sun glow drawn over the far ridges: light spilling across them. */
    private void drawSunBloom(Canvas c) {
        final float clear = 1f - 0.85f * weather.cloud;
        if (sunVis > 0.01f) {
            float a = (0.26f + 0.42f * (1f - clamp01(sunElev))) * sunVis * clear;
            drawGlow(c, env.halo[env.phaseA], sunX, sunY, vh * 0.50f, a * (1f - env.blend));
            drawGlow(c, env.halo[env.phaseB], sunX, sunY, vh * 0.50f, a * env.blend);
        } else if (moonVis > 0.01f) {
            drawGlow(c, env.halo[EnvironmentPalette.NIGHT], moonX, moonY, vh * 0.34f, 0.22f * moonVis * clear);
        }
    }

    private void drawMoon(Canvas c) {
        if (moonVis <= 0.01f) {
            return;
        }
        final float clear = 1f - 0.85f * weather.cloud;
        drawGlow(c, env.halo[EnvironmentPalette.NIGHT], moonX, moonY, vh * 0.42f, 0.6f * moonVis * clear);
        fill.setColor(EnvironmentPalette.withAlpha(0xFFEAF2FF, (int) (255f * moonVis * (0.4f + 0.6f * clear))));
        c.save();
        c.translate(moonX, moonY);
        c.rotate(-24f);
        c.drawPath(moonPath, fill);
        c.restore();
    }

    /** Wind combs the tops of clouds into long tails. Their undersides take the sky's colour. */
    private void drawClouds(Canvas c, float camX, float time) {
        final float cover = weather.cloud;
        final int sunlit = env.color[EnvironmentPalette.CLOUD];
        final int shadow = gradeLikeSky(env.color[EnvironmentPalette.SKY_TOP]);
        for (int i = 0; i < CLOUDS + 3; i++) {
            boolean deck = i >= CLOUDS;
            if (deck && cover <= 0.24f) {
                break;
            }
            int q = terrain.scenerySeed + i * 167;
            float w = deck ? 1440f : 410f * cloudScale[i] * (1f + 0.42f * cover);
            float h = deck ? 86f + 105f * cover : 12f + 27f * FastRandom.hash(q);
            // Keep the wrap interval fixed when cloud cover changes, even late in a run.
            float span = vw + (deck ? 1440f : 590f * cloudScale[i]) + 100f;
            float distance = deck ? 0.014f : 0.018f + 0.009f * cloudScale[i];
            float m = (deck ? (i - CLOUDS) / 3f : cloudX[i] + 0.13f * FastRandom.hash(q + 41)) * span
                    - camX * distance - (time + weather.windTime * 0.63f) * (deck ? 9f : cloudSpeed[i]);
            m -= span * (float) Math.floor(m / span);
            float x = m - w - 50f;
            float y = deck ? h * (0.57f + (i - CLOUDS) * 0.42f)
                    : cloudY[i] + 66f * (FastRandom.hash(q + 27) - 0.5f);
            if (x > vw || x + w < 0f) {
                continue;
            }
            float depth = deck ? (cover - 0.24f) * 1.27f : 1f - 0.72f * env.night;
            float bend = h * (FastRandom.hash(q + 1) - 0.5f);
            float crown = 0.28f + 0.50f * FastRandom.hash(q + 2);
            path.rewind();
            path.moveTo(x, y);
            for (int j = 1; j < 24; j++) {
                float t = j / 24f;
                float lift = t < crown ? t / crown : (1f - t) / (1f - crown);
                float billow = 0.41f + 0.58f * FastRandom.hash(q + j / 3)
                        + 0.28f * FastRandom.hash(q + 3 * j);
                float cy = y + bend * t - h * lift * billow;
                path.quadTo(x + (t - 0.018f) * w, cy, x + w * t, cy + h * lift * 0.065f);
            }
            path.lineTo(x + w, y + bend);
            path.cubicTo(x + w * 0.6f, y + bend * 0.5f + h * 0.14f,
                    x + w * 0.47f, y + h * 0.09f, x, y);
            path.close();
            int tone = EnvironmentPalette.lerpColor(sunlit, shadow, deck ? 0.81f : cover * 0.48f);
            fill.setColor(EnvironmentPalette.withAlpha(tone, (int) (depth * (deck ? 98f : 90f))));
            c.drawPath(path, fill);
            if (!deck) {
                // Detached filaments of cloud above and below the bank.
                path.rewind();
                for (int j = 0; j < 4; j++) {
                    float u = FastRandom.hash(q + j * 7) * 0.65f;
                    float cy = y + bend * u + h * (j == 0 ? -0.66f : 0.12f * j);
                    float len = w * (0.08f + 0.26f * FastRandom.hash(q + j + 8));
                    float cx = x + w * u;
                    path.moveTo(cx, cy);
                    path.quadTo(cx + len * 0.65f, cy - h * 0.17f, cx + len, cy + bend * 0.14f);
                    path.close();
                }
                fill.setColor(EnvironmentPalette.withAlpha(tone, (int) (depth * 55f)));
                c.drawPath(path, fill);
            }
        }
    }

    /** A loose flock alternates a few wing beats with longer glides over the pass. */
    private void drawBirds(Canvas c, float camX, float time) {
        float vis = (1f - env.night) * (1f - Math.max(weather.rain, weather.snow)) * (1f - weather.fog);
        if (vis < 0.05f) {
            return;
        }
        final float loop = vw * 1.65f + 360f;
        float m = vw * 0.78f - time * 34f - camX * 0.045f;
        int pass = (int) Math.floor(m / loop);
        float fx = m - loop * pass - 290f;
        if (fx > vw + 20f) {
            return;
        }
        int seed = pass * 89 + terrain.scenerySeed;
        float fy = vh * (0.13f + 0.19f * FastRandom.hash(seed)) + 19f * (float) Math.sin(time * 0.48f);
        int count = 3 + (int) (FastRandom.hash(seed + 1) * 4f);
        path.rewind();
        for (int i = 0; i < count; i++) {
            int q = seed + i * 37;
            float bx = fx + i * 33f + 16f * FastRandom.hash(q + 2);
            float by = fy + (FastRandom.hash(q + 3) - 0.5f) * (14f + 13f * i)
                    + 9f * (float) Math.sin(0.86f * time + i);
            float wing = 5f + 5f * FastRandom.hash(q + 4);
            float beat = clamp01(2.4f * (float) Math.sin(1.6f * time + i * 0.8f));
            float lift = wing * (0.26f + beat * 0.65f * (float) Math.sin(time * 10f + i * 2.4f));
            float bank = wing * 0.31f * (float) Math.sin(time * 1.4f + i);
            path.moveTo(bx - wing, by - lift + bank);
            path.quadTo(bx - 3f, by - 4f, bx, by - 1.2f);
            path.quadTo(bx + 3f, by - 4f, bx + wing, by - lift - bank);
            path.quadTo(bx + 4f, by - 2f, bx, by + 1.4f);
            path.quadTo(bx - 4f, by - 2f, bx - wing, by - lift + bank);
        }
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.SILHOUETTE], (int) (181f * vis)));
        c.drawPath(path, fill);
    }

    // ------------------------------------------------------------------ ridges

    private void clipBehind(Canvas c, float bottom) {
        c.save();
        c.clipRect(0f, 0f, vw, bottom);
    }

    /** Shelters and relics share the colour of their ridge and sit under the same mist. */
    private void drawRidgeLandmarks(Canvas c, Foothill ridge, float off, int color,
                                    float cell, float scale, float time) {
        final int k0 = (int) Math.floor((off - 260f) / cell);
        final int k1 = (int) Math.floor((off + vw + 260f) / cell);
        for (int k = k0; k <= k1; k++) {
            int q = k * 73 + terrain.scenerySeed + (ridge == woods ? 303 : 404);
            float h = FastRandom.hash(q);
            if (h < 0.28f) {
                continue;
            }
            float wx = k * cell + cell * (0.22f + 0.56f * FastRandom.hash(q + 5));
            float sx = wx - off;
            float by = ridge.ground(sx);
            float s = scale * (0.8f + FastRandom.hash(q + 91) * 0.5f);
            if (h < 0.68f) {
                drawShelter(c, sx, by, s, color, q, time);
                if (h > 0.46f) {
                    float dx = (103f + 74f * FastRandom.hash(q + 1)) * s;
                    drawShelter(c, sx + dx, ridge.ground(sx + dx),
                            s * 0.72f, color, q + 13, time);
                }
                continue;
            }
            float lampHeight;
            path.rewind();
            if (h < 0.86f) {
                addTower(sx, by, s);
                lampHeight = 136f;
            } else if (h < 0.96f) {
                addArch(sx, by, s);
                lampHeight = 114f;
            } else {
                addRing(sx, by, s);
                lampHeight = 68f;
            }
            fill.setColor(color);
            c.drawPath(path, fill);
            if (env.lights > 0.03f) {
                float flicker = 0.86f + 0.14f * (float) Math.sin(time * 2.7f + k * 1.9f);
                lamp(c, sx, by - lampHeight * s, 5.5f * s, flicker * env.lights);
            }
        }
    }

    /** A snow-covered roof, two low windows and smoke carried downwind from the chimney. */
    private void drawShelter(Canvas c, float x, float y, float size, int color, int key, float time) {
        c.save();
        c.translate(x, y);
        c.scale(size, size);
        float ridge = -66f - 14f * FastRandom.hash(key + 4);
        float roof = -34f - 10f * FastRandom.hash(key + 7);
        fill.setColor(color);
        path.rewind();
        path.moveTo(-43f, 32f);
        path.lineTo(-43f, roof);
        path.lineTo(-54f, roof);
        path.lineTo(-15f, ridge);
        path.lineTo(24f, ridge);
        path.lineTo(55f, roof);
        path.lineTo(44f, roof);
        path.lineTo(44f, 32f);
        path.close();
        c.drawPath(path, fill);
        c.drawRect(10f, ridge - 14f, 18f, ridge + 3f, fill);
        path.rewind();
        path.moveTo(-54f, roof);
        path.lineTo(-15f, ridge - 3f);
        path.lineTo(25f, ridge - 3f);
        path.lineTo(54f, roof);
        path.lineTo(16f, roof - 4f);
        path.lineTo(-15f, ridge + 6f);
        path.close();
        fill.setColor(EnvironmentPalette.lerpColor(color, env.color[EnvironmentPalette.TERRAIN], 0.52f));
        c.drawPath(path, fill);
        if (env.lights > 0.03f) {
            fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.LIGHT],
                    (int) (240f * env.lights)));
            c.drawRect(-24f, roof + 8f, -16f, roof + 18f, fill);
            c.drawRect(15f, roof + 9f, 22f, roof + 18f, fill);
            drawGlow(c, env.lampGlow, -20f, roof + 13f, 24f, env.lights * 0.63f);
        }
        float wind = 32f + 104f * weather.wind;
        float drift = 0.9f * time + key % 19;
        path.rewind();
        path.moveTo(11f, ridge - 14f);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i <= 12; i++) {
                float t = side < 0 ? i / 12f : 1f - i / 12f;
                float sway = 13f * t * (float) Math.sin(drift - t * 7f);
                float width = (1f - t) * (3f + t * 33f);
                float sx = 14f - wind * t * t + sway + side * width;
                path.lineTo(sx, ridge - 13f - 103f * t);
            }
        }
        path.close();
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.CLOUD], 72));
        c.drawPath(path, fill);
        c.restore();
    }

    /** A lit window: a warm dot inside a soft glow. */
    private void lamp(Canvas c, float x, float y, float r, float lit) {
        drawGlow(c, env.lampGlow, x, y, r * 6f, 0.8f * lit);
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.LIGHT], (int) (255f * (lit > 1f ? 1f : lit))));
        c.drawCircle(x, y, r * 0.55f, fill);
    }

    private void addTower(float x, float baseY, float s) {
        float top = baseY - 120f * s;
        path.moveTo(x - 17f * s, baseY + 30f);
        path.lineTo(x - 12f * s, top);
        path.lineTo(x - 19f * s, top - 8f * s);
        path.lineTo(x - 19f * s, top - 24f * s);
        path.lineTo(x - 8f * s, top - 24f * s);
        path.lineTo(x, top - 46f * s);
        path.lineTo(x + 8f * s, top - 24f * s);
        path.lineTo(x + 19f * s, top - 24f * s);
        path.lineTo(x + 19f * s, top - 8f * s);
        path.lineTo(x + 12f * s, top);
        path.lineTo(x + 17f * s, baseY + 30f);
        path.close();
    }

    private void addArch(float x, float baseY, float s) {
        float outer = 58f * s;
        float inner = 36f * s;
        float spring = baseY - 70f * s;
        path.moveTo(x - outer, baseY + 30f);
        path.lineTo(x - outer, spring);
        path.arcTo(x - outer, spring - outer, x + outer, spring + outer, 180f, 180f, false);
        path.lineTo(x + outer, baseY + 30f);
        path.lineTo(x + inner, baseY + 30f);
        path.lineTo(x + inner, spring);
        path.arcTo(x - inner, spring - inner, x + inner, spring + inner, 0f, -180f, false);
        path.lineTo(x - inner, baseY + 30f);
        path.close();
    }

    /** A stone hoop on a plinth; the inner circle is wound the other way so it stays open. */
    private void addRing(float x, float baseY, float s) {
        final float r = 52f * s;
        final float cy = baseY - r - 16f * s;
        path.moveTo(x - 26f * s, baseY + 30f);
        path.lineTo(x - 16f * s, cy + r - 6f * s);
        path.lineTo(x + 16f * s, cy + r - 6f * s);
        path.lineTo(x + 26f * s, baseY + 30f);
        path.close();
        path.addCircle(x, cy, r, Path.Direction.CW);
        path.addCircle(x, cy, r - 11f * s, Path.Direction.CCW);
    }

    // ------------------------------------------------------------------ weather

    /** Overcast and fog take the contrast out of the distance before the slope is drawn. */
    private void drawBackGrade(Canvas c) {
        weatherTint(c, 0.14f * weather.cloud + 0.24f * weather.fog, 0xFF12162A, 0.16f * weather.storm);
    }

    private void drawFrontGrade(Canvas c) {
        weatherTint(c, 0.10f * weather.fog + 0.03f * weather.cloud, 0xFFDCE6FF, weather.flash * (34f / 255f));
    }

    private void drawLightning(Canvas c) {
        if (weather.flash > 0.01f) {
            fill.setColor(EnvironmentPalette.withAlpha(0xFFDCE6FF, (int) (weather.flash * 105f)));
            c.drawRect(0f, 0f, vw, vh, fill);
        }
        if (weather.boltLife <= 0f) {
            return;
        }
        path.rewind();
        path.moveTo(weather.boltX[0], weather.boltY[0]);
        for (int i = 1; i < WeatherSystem.BOLT_POINTS; i++) {
            path.lineTo(weather.boltX[i], weather.boltY[i]);
        }
        path.moveTo(weather.branchX[0], weather.branchY[0]);
        for (int i = 1; i < WeatherSystem.BRANCH_POINTS; i++) {
            path.lineTo(weather.branchX[i], weather.branchY[i]);
        }
        stroke.setColor(0x66BFD2FF);
        stroke.setStrokeWidth(11f);
        c.drawPath(path, stroke);
        stroke.setColor(0xFFFFFFFF);
        stroke.setStrokeWidth(3f);
        c.drawPath(path, stroke);
    }

    /** Wide, soft banks of fog drifting across the scene; half behind the slope, half in front. */
    private void drawFog(Canvas c, float camX, float time, boolean front) {
        final float amount = weather.fog;
        if (amount < 0.03f) {
            return;
        }
        final float span = vw + 1400f;
        shaderPaint.setColor(0xFFFFFFFF);
        for (int i = front ? 1 : 0; i < FOG_PUFFS; i += 2) {
            float m = seedX[i] * span - time * (14f + 9f * i) - camX * (front ? 0.22f : 0.08f);
            m -= span * (float) Math.floor(m / span);
            float x = m - 700f;
            float y = vh * (front ? 0.62f + 0.3f * seedY[i] : 0.34f + 0.4f * seedY[i]);
            float a = amount * (front ? 0.42f : 0.62f);
            c.save();
            c.translate(x, y);
            c.scale(560f + 220f * seedA[i], 110f + 60f * seedA[i]);
            shaderPaint.setShader(env.fogPuff[env.phaseA]);
            shaderPaint.setAlpha((int) (a * (1f - env.blend) * 255f));
            c.drawCircle(0f, 0f, 1f, shaderPaint);
            if (env.blend > 0.004f) {
                shaderPaint.setShader(env.fogPuff[env.phaseB]);
                shaderPaint.setAlpha((int) (a * env.blend * 255f));
                c.drawCircle(0f, 0f, 1f, shaderPaint);
            }
            c.restore();
        }
        shaderPaint.setShader(null);
    }

    /**
     * Snow and rain. Both are stateless: every flake's position is a function of time, the
     * camera and a fixed seed, wrapped around the screen, so there is nothing to simulate or
     * store. Three depths give parallax; the nearest is drawn in front of the slope.
     */
    private void drawPrecipitation(Canvas c, float camX, float time, boolean front) {
        final float wind = weather.wind;
        final float w = vw + 80f;
        final float h = vh + 60f;
        for (int pass = 0; pass < 2; pass++) {
            boolean snow = pass == 0;
            float amount = snow ? weather.snow : weather.rain;
            if (amount < 0.02f) {
                continue;
            }
            int limit = Math.min(PRECIP, (int) (PRECIP * amount));
            int tone = EnvironmentPalette.lerpColor(env.color[snow ? EnvironmentPalette.RIM
                    : EnvironmentPalette.HAZE], 0xFFFFFFFF, 0.56f);
            // Batch grains of similar size and depth. A change in wind stretches the streaks
            // continuously, while their positions use the integral of the wind.
            for (int group = 0; group < 6; group++) {
                int depth = group % 3;
                if ((depth == 2) != front) {
                    continue;
                }
                float ds = 0.55f + 0.45f * depth;
                float slant = -(0.20f + 0.28f * wind);
                float trail = 0.034f * clamp01((wind - 0.33f) * 1.6f);
                int count = 0;
                for (int i = group; i < limit; i += 6) {
                    float x, y, dx, dy;
                    if (snow) {
                        float fall = (60f + 78f * seedA[i]) * ds;
                        x = seedX[i] * w - (time * 40f + weather.windTime * 300f + camX * 0.25f) * ds;
                        x += (float) Math.sin(time * (0.8f + seedA[i]) + seedA[i] * 40f) * 14f * ds;
                        y = seedY[i] * h + (time + 0.6f * weather.windTime) * fall;
                        y -= h * (float) Math.floor(y / h);
                        dx = (40f + 300f * wind) * ds * trail;
                        dy = -fall * (1f + 0.6f * wind) * trail;
                    } else {
                        float fall = (1500f + 600f * seedA[i]) * ds;
                        y = seedY[i] * h + time * fall;
                        y -= h * (float) Math.floor(y / h);
                        x = seedX[i] * w + y * slant - camX * 0.3f * ds;
                        dy = (18f + 29f * seedA[i]) * ds;
                        dx = slant * dy;
                    }
                    x -= w * (float) Math.floor(x / w) + 40f;
                    y -= 30f;
                    precipitation[count++] = x;
                    precipitation[count++] = y;
                    if (!snow || trail > 0f) {
                        precipitation[count++] = x + dx;
                        precipitation[count++] = y + dy;
                    }
                }
                float size = group < 3 ? 1f : 0.66f;
                int opacity = snow ? (depth == 1 ? 175 : 124) : (front ? 93 : 74);
                stroke.setColor(EnvironmentPalette.withAlpha(tone, opacity));
                stroke.setStrokeWidth(ds * size * (snow ? 5.2f - 2.2f * wind : 1.65f));
                if (snow && trail == 0f) {
                    c.drawPoints(precipitation, 0, count, stroke);
                } else {
                    c.drawLines(precipitation, 0, count, stroke);
                }
            }
        }
    }

    /** Fireflies of warm light drifting over the snow on clear evenings and nights. */
    private void drawMotes(Canvas c, float camX, float time, float clearSky) {
        float vis = env.lights * clearSky * (1f - weather.fog);
        if (vis < 0.05f) {
            return;
        }
        final float w = vw + 120f;
        for (int i = 0; i < MOTES; i++) {
            float x = seedX[i] * w - camX * 0.45f + 50f * (float) Math.sin(time * 0.31f + i * 1.7f);
            x -= w * (float) Math.floor(x / w);
            x -= 60f;
            float y = vh * (0.46f + 0.36f * seedY[i]) + 20f * (float) Math.sin(time * 0.7f + i * 2.3f);
            float tw = 0.5f + 0.5f * (float) Math.sin(time * 1.9f + i * 3.1f);
            drawGlow(c, env.lampGlow, x, y, 11f, 0.7f * vis * tw);
        }
    }

    // ------------------------------------------------------------------ world layer

    /** Smooth variation fixed to the ground, including when the camera zooms. */
    private static float swell(float u, int seed) {
        int i = (int) Math.floor(u);
        float f = u - i;
        float a = FastRandom.hash(seed + i);
        return a + (FastRandom.hash(seed + i + 1) - a) * f * f * (3f - 2f * f);
    }

    private float snowEdge(float wx, float camX, float camY) {
        float x = wx - camX;
        float y = terrain.groundAt(wx) - camY;
        int seed = terrain.scenerySeed;
        float dune = swell(wx / 425f, seed);
        float lip = swell(wx / 165f, seed + 413);
        float deep = swell(wx / 680f, seed + 683);
        snowSurface.lineTo(x, y);
        drift.lineTo(x, y + 6f + 125f * dune * dune + 19f * lip);
        bank.lineTo(x, y + 108f + 188f * deep + 52f * dune);
        return y;
    }

    private void snowBase(float x, float y) {
        snowSurface.lineTo(x, y);
        drift.lineTo(x, y);
        bank.lineTo(x, y);
    }

    /** Sample the spline once for the snow, lighting and the background's lower clip. */
    private float prepareTerrain(float camX, float camY, float left, float right, float bottom) {
        final float low = bottom + 80f - camY;
        float x = (float) Math.floor(left / TERRAIN_STEP) * TERRAIN_STEP;
        snowSurface.rewind();
        drift.rewind();
        bank.rewind();
        rimLow.rewind();
        rimMid.rewind();
        rimHigh.rewind();
        snowSurface.moveTo(x - camX, low);
        drift.moveTo(x - camX, low);
        bank.moveTo(x - camX, low);
        float lowest = -vh * 2f;
        int gap = -1;
        int lastBucket = -1;
        float lastX = x;
        float lastY = 0f;
        for (; x <= right + TERRAIN_STEP; x += TERRAIN_STEP) {
            int k = terrain.gapAt(x);
            if (k >= 0) {
                if (gap < 0) {
                    float gx = terrain.gapX0[k];
                    snowEdge(gx, camX, camY);
                    snowBase(gx - 8f - camX, low);
                    gap = k;
                    lowest = low;
                }
                lastX = x;
                continue;
            }
            if (gap >= 0) {
                float gx = terrain.gapX1[gap];
                snowBase(gx + 8f - camX, low);
                lastY = snowEdge(gx, camX, camY);
                lastX = gx;
                lastBucket = -1;
                gap = -1;
            }
            float y = snowEdge(x, camX, camY);
            lowest = Math.max(lowest, y);
            if (x > lastX) {
                float slope = (y - lastY) / (x - lastX);
                float light = (slope * lightX - lightY) / (float) Math.sqrt(1f + slope * slope);
                int bucket = light < 0.38f ? 0 : (light < 0.72f ? 1 : 2);
                Path target = bucket == 0 ? rimLow : (bucket == 1 ? rimMid : rimHigh);
                if (bucket != lastBucket) {
                    target.moveTo(lastX - camX, lastY);
                }
                target.lineTo(x - camX, y);
                lastBucket = bucket;
            }
            lastX = x;
            lastY = y;
        }
        snowBase(lastX - camX, low);
        snowSurface.close();
        drift.close();
        bank.close();
        return lowest;
    }

    private void drawTerrain(Canvas c, float camX, float camY, float left, float right, float bottom) {
        final float low = bottom + 80f - camY;
        final int snow = env.color[EnvironmentPalette.TERRAIN];
        final int shade = env.color[EnvironmentPalette.SHADE];
        fill.setColor(snow);
        c.drawPath(snowSurface, fill);
        fill.setColor(EnvironmentPalette.lerpColor(snow, shade, 0.33f));
        c.drawPath(drift, fill);
        fill.setColor(EnvironmentPalette.lerpColor(snow, shade, 0.53f));
        c.drawPath(bank, fill);
        drawSnowFurrows(c, left, right, camX, camY);
        int shadow = EnvironmentPalette.lerpColor(shade, env.color[EnvironmentPalette.TREE], 0.32f);
        fill.setColor(EnvironmentPalette.withAlpha(shadow, (int) (18f + 50f * lightPower)));
        c.drawPath(treeShadows, fill);
        shaderPaint.setColor(0xFFFFFFFF);
        shaderPaint.setShader(env.terrainShade);
        c.drawPath(snowSurface, shaderPaint);
        shaderPaint.setShader(null);

        // Jagged rock faces on both sides of every chasm.
        final int cliff = EnvironmentPalette.lerpColor(shade, env.color[EnvironmentPalette.SILHOUETTE], 0.55f);
        final int facet = EnvironmentPalette.lerpColor(cliff, snow, 0.24f);
        for (int k = 0; k < TerrainGenerator.MAX_GAPS; k++) {
            float x0 = terrain.gapX0[k];
            float x1 = terrain.gapX1[k];
            if (x1 < left - 120f || x0 > right + 120f) {
                continue;
            }
            drawCliff(c, x0 - camX, terrain.groundAt(x0) - camY, 1f, low, cliff, facet);
            drawCliff(c, x1 - camX, terrain.groundAt(x1) - camY, -1f, low, cliff, facet);
        }

        final int rim = env.color[EnvironmentPalette.RIM];
        stroke.setStrokeWidth(3.3f);
        stroke.setColor(EnvironmentPalette.withAlpha(rim, (int) (64f + 40f * lightPower)));
        c.drawPath(rimLow, stroke);
        stroke.setColor(EnvironmentPalette.withAlpha(rim, (int) (112f + 90f * lightPower)));
        c.drawPath(rimMid, stroke);
        stroke.setColor(EnvironmentPalette.withAlpha(rim, (int) (150f + 105f * lightPower)));
        c.drawPath(rimHigh, stroke);
    }

    /** Thin wind-scoured streaks just below the lip, broken into patches by the terrain. */
    private void drawSnowFurrows(Canvas c, float left, float right, float camX, float camY) {
        int start = (int) Math.floor((left - 350f) / 300f);
        int end = (int) Math.floor(right / 300f);
        path.rewind();
        for (int i = start; i <= end; i++) {
            int q = (i + terrain.scenerySeed) * 31;
            if (FastRandom.hash(q) < 0.40f) {
                continue;
            }
            for (int j = 0; j < 5; j++) {
                int k = q + j * 37;
                float wx = i * 300f + 191f * FastRandom.hash(k + 2);
                float w = 31f + 137f * FastRandom.hash(k + 1);
                if (terrain.gapNear(wx, wx + w)) {
                    continue;
                }
                float depth = 14f + FastRandom.hash(k + 5) * 54f;
                float x = wx - camX;
                float y = terrain.groundAt(wx) - camY + depth;
                float endY = terrain.groundAt(wx + w) - camY + depth - 9f;
                float midY = terrain.groundAt(wx + w * 0.7f) - camY + depth - 3f;
                float thick = 1f + FastRandom.hash(k + 7) * 5f;
                path.moveTo(x, y);
                path.quadTo(x + w * 0.7f, midY + thick, x + w, endY);
                path.quadTo(x + w * 0.7f, midY, x, y);
            }
        }
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.RIM], 64));
        c.drawPath(path, fill);
    }

    private void drawBoardShadow(Canvas c, float px, float py, float camX, float camY) {
        if (player.ragdoll || terrain.gapNear(px - 45f, px + 45f) || terrain.rampAt(px) >= 0) {
            return;
        }
        float ground = terrain.groundAt(px);
        float near = clamp01(1f - (ground - py) / 230f);
        if (near < 0.01f) {
            return;
        }
        c.save();
        c.translate(px - camX, ground - camY + 1.4f);
        c.skew(0f, terrain.slopeAt(px));
        float r = 32f + 11f * near;
        fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.SILHOUETTE],
                (int) (near * 75f)));
        c.drawOval(-r, -1.5f, r, 3.5f, fill);
        c.restore();
    }

    /** One rock face. {@code dir} is +1 for a wall facing right, -1 for a wall facing left. */
    private void drawCliff(Canvas c, float ex, float ey, float dir, float low, int cliff, int facet) {
        path.rewind();
        path.moveTo(ex - 36f * dir, ey + 34f);
        path.lineTo(ex + 1f * dir, ey + 7f);
        path.lineTo(ex + 17f * dir, ey + 66f);
        path.lineTo(ex - 4f * dir, ey + 114f);
        path.lineTo(ex + 23f * dir, ey + 206f);
        path.lineTo(ex + 6f * dir, ey + 294f);
        path.lineTo(ex + 31f * dir, ey + 430f);
        path.lineTo(ex + 14f * dir, low);
        path.lineTo(ex - 96f * dir, low);
        path.lineTo(ex - 78f * dir, ey + 310f);
        path.lineTo(ex - 52f * dir, ey + 196f);
        path.lineTo(ex - 70f * dir, ey + 116f);
        path.close();
        fill.setColor(cliff);
        c.drawPath(path, fill);
        path.rewind();
        path.moveTo(ex + 1f * dir, ey + 7f);
        path.lineTo(ex + 17f * dir, ey + 66f);
        path.lineTo(ex - 4f * dir, ey + 114f);
        path.lineTo(ex - 34f * dir, ey + 74f);
        path.close();
        path.moveTo(ex + 23f * dir, ey + 206f);
        path.lineTo(ex + 6f * dir, ey + 294f);
        path.lineTo(ex - 40f * dir, ey + 250f);
        path.close();
        fill.setColor(facet);
        c.drawPath(path, fill);
    }

    /** Layered mist that fills the depth of every visible chasm and softens the rock faces. */
    private void drawChasmMist(Canvas c, float camX, float camY, float left, float right, float bottom) {
        for (int k = 0; k < TerrainGenerator.MAX_GAPS; k++) {
            float x0 = terrain.gapX0[k];
            float x1 = terrain.gapX1[k];
            if (x1 < left || x0 > right) {
                continue;
            }
            float top = Math.min(terrain.groundAt(x0), terrain.groundAt(x1)) - camY + 65f;
            mist(c, top, 370f, 0.70f, x0 - camX - 40f, x1 - camX + 40f, bottom - camY);
        }
    }

    // ------------------------------------------------------------------ trees

    /** Irregular stands alternate with open stretches. The back row recedes into the haze. */
    private void drawGroves(Canvas c, float camX, float camY, float left, float right,
                            float time, boolean backRow) {
        final float cell = 460f;
        final int tree = env.color[EnvironmentPalette.TREE];
        final int haze = env.color[EnvironmentPalette.HAZE];
        final int snow = env.color[EnvironmentPalette.RIM];
        int k0 = (int) Math.floor((left - 380f) / cell);
        int k1 = (int) Math.floor((right + 380f) / cell);
        for (int k = k0; k <= k1; k++) {
            int q = (k + terrain.scenerySeed) * 113;
            float stand = FastRandom.hash(q + 3);
            if (stand < 0.37f) {
                continue;
            }
            float center = k * cell + (0.17f + 0.66f * FastRandom.hash(q + 2)) * cell;
            int count = backRow ? (stand > 0.54f ? 2 + (int) (stand * 3f) : 0)
                    : (stand > 0.79f ? 2 : 1);
            for (int j = 0; j < count; j++) {
                int key = q + j * 27 + (backRow ? 61 : 0);
                float wx = center + (j == 0 && !backRow ? 0f : (FastRandom.hash(key + 19) - 0.5f) * 335f);
                if (wx < left - 210f || wx > right + 210f || terrain.gapNear(wx - 90f, wx + 90f)
                        || terrain.rampAt(wx) >= 0) {
                    continue;
                }
                float bx = wx - camX;
                float by = terrain.groundAt(wx) - camY;
                float size = (132f + 180f * FastRandom.hash(key + 8)) * (backRow ? 0.62f : 1f);
                float air = (backRow ? 0.38f : 0.08f) + 0.18f * FastRandom.hash(key + 16)
                        + 0.16f * weather.fog;
                int color = EnvironmentPalette.lerpColor(tree, haze, air);
                if (!backRow && FastRandom.hash(key + 1) < 0.15f) {
                    drawFrostTree(c, bx, by, size, color, key);
                } else {
                    int dust = EnvironmentPalette.lerpColor(color, snow, backRow ? 0.21f : 0.36f);
                    drawFir(c, bx, by, size, color, dust, key, time);
                }
                if (!backRow) {
                    addTreeShadow(wx, camX, camY, size);
                }
            }
        }
    }

    private void drawFir(Canvas c, float bx, float by, float height, int color, int dust,
                         int key, float time) {
        FirSilhouette fir = firs[Math.floorMod(key, firs.length)];
        float gust = (float) Math.sin(time * 1.7f + key % 23) * (0.006f + weather.wind * 0.024f);
        float lean = (FastRandom.hash(key + 13) - 0.34f) * 0.16f + 0.035f * weather.wind + gust;
        float width = height * (0.72f + 0.56f * FastRandom.hash(key + 14));
        c.save();
        c.translate(bx, by);
        c.skew(lean, 0f);
        c.scale(width / 200f, height / 200f);
        fill.setColor(color);
        c.drawPath(fir.needles, fill);
        if (dust != 0) {
            float bias = 0.42f * lightX * lightPower;
            fill.setColor(EnvironmentPalette.withAlpha(dust, (int) (255f * (0.55f - bias))));
            c.drawPath(fir.leftSnow, fill);
            fill.setColor(EnvironmentPalette.withAlpha(dust, (int) (255f * (0.55f + bias))));
            c.drawPath(fir.rightSnow, fill);
        }
        c.restore();
    }

    /** Project onto the snow rather than across the sky on the far side of a crest. */
    private void addTreeShadow(float wx, float camX, float camY, float size) {
        float reach = -lightX * size * 0.85f;
        if (terrain.gapNear(wx + Math.min(0f, reach), wx + Math.max(0f, reach))) {
            return;
        }
        float depth = size * (0.12f + 0.14f * Math.abs(lightX));
        treeShadows.moveTo(wx - camX, terrain.groundAt(wx) - camY);
        for (int side = -1; side <= 1; side += 2) {
            for (int j = 1; j <= 10; j++) {
                float t = side < 0 ? j * 0.1f : 1f - j * 0.1f;
                float width = (1f - t) * Math.min(1f, t * t * 14f + 0.08f)
                        * (j % 2 == 0 ? 0.130f : 0.098f) * size;
                float x = wx + t * reach + side * width;
                treeShadows.lineTo(x - camX, terrain.groundAt(x) - camY + t * depth + 2f);
            }
        }
        treeShadows.close();
    }

    private void drawFrostTree(Canvas c, float bx, float by, float s, int color, int key) {
        float h = s * 0.72f;
        float lean = (FastRandom.hash(key + 5) - 0.67f) * h * 0.24f;
        path.rewind();
        path.moveTo(bx - s * 0.018f, by + 10f);
        path.quadTo(bx - s * 0.014f, by - h * 0.52f, bx + lean, by - h);
        path.quadTo(bx + s * 0.009f, by - h * 0.55f, bx + s * 0.018f, by + 10f);
        path.close();
        fill.setColor(color);
        c.drawPath(path, fill);
        stroke.setColor(color);
        for (int j = 0; j < 9; j++) {
            float t = 0.24f + 0.082f * j;
            float px = bx + lean * t * t;
            float py = by - h * t;
            float side = (j & 1) == 0 ? 1f : -1f;
            float reach = s * (0.16f + 0.21f * FastRandom.hash(key + j)) * (1f - t);
            float ex = px + side * reach;
            float ey = py - reach * (0.75f + FastRandom.hash(key - j));
            path.rewind();
            path.moveTo(px, py);
            path.quadTo(ex, py - reach * 0.48f, ex, ey);
            stroke.setStrokeWidth(1.3f + 2.8f * (1f - t));
            c.drawPath(path, stroke);
            path.rewind();
            path.moveTo(px + side * reach * 0.51f, py - reach * 0.30f);
            path.lineTo(px + side * reach * 0.46f, ey);
            path.moveTo(ex, ey);
            path.lineTo(ex + side * reach * 0.27f, ey - reach * 0.34f);
            path.moveTo(ex, ey);
            path.lineTo(ex - side * reach * 0.08f, ey - reach * 0.5f);
            stroke.setStrokeWidth(1.2f);
            c.drawPath(path, stroke);
        }
    }

    // ------------------------------------------------------------------ landmarks on the slope

    /**
     * Relics of the Zenith standing on the slope behind the rider: an arch gate, a beacon
     * tower, a row of lantern posts or a sun ring. All of them are either far taller than the
     * rider or pencil-thin, stand on the ground behind the rider's line and never glow teal, so
     * they cannot be taken for a crystal barrier. Their lanterns are dark by day and glow warmly from
     * dusk till dawn.
     */
    private void drawLandmarks(Canvas c, float camX, float camY, float left, float right, float time) {
        final float cell = 2400f;
        // Weathered stone in a mid tone: clearly scenery, and distinct from the black foreground.
        final int body = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.MID], 0.5f);
        final int facet = EnvironmentPalette.lerpColor(body, env.color[EnvironmentPalette.RIM], 0.18f);
        final int dark = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.MID], 0.2f);
        final float lit = env.lights;
        final int seed = terrain.scenerySeed;
        final int k0 = (int) Math.floor((left - 500f) / cell);
        final int k1 = (int) Math.floor((right + 500f) / cell);
        for (int k = k0; k <= k1; k++) {
            final int q = k + seed;
            float h = FastRandom.hash(q * 53 + 17);
            if (h < 0.34f) {
                continue;
            }
            float wx = k * cell + 500f + FastRandom.hash(q * 29 + 3) * 1400f;
            if (terrain.gapNear(wx - 280f, wx + 280f) || terrain.rampAt(wx) >= 0
                    || terrain.rampAt(wx - 150f) >= 0 || terrain.rampAt(wx + 150f) >= 0) {
                continue;
            }
            float bx = wx - camX;
            float by = terrain.groundAt(wx) - camY;
            if (h < 0.54f) {
                drawArchGate(c, bx, by, body, facet, lit, time, k);
            } else if (h < 0.72f) {
                drawBeacon(c, bx, by, body, facet, lit, time, k);
            } else if (h < 0.88f) {
                drawLanternPosts(c, wx, camX, camY, dark, lit, time, k);
            } else {
                drawSunRing(c, bx, by, body, facet, lit, time, k);
            }
        }
    }

    private void drawArchGate(Canvas c, float bx, float by, int body, int facet, float lit, float time, int k) {
        final float outer = 96f;
        final float inner = 62f;
        final float spring = by - 150f;
        final float foot = by + 95f;
        path.rewind();
        path.moveTo(bx - outer, foot);
        path.lineTo(bx - outer, spring);
        path.arcTo(bx - outer, spring - outer, bx + outer, spring + outer, 180f, 180f, false);
        path.lineTo(bx + outer, foot);
        path.lineTo(bx + inner, foot);
        path.lineTo(bx + inner, spring);
        path.arcTo(bx - inner, spring - inner, bx + inner, spring + inner, 0f, -180f, false);
        path.lineTo(bx - inner, foot);
        path.close();
        path.addRect(bx - outer - 9f, spring - 7f, bx - inner + 9f, spring + 9f, Path.Direction.CW);
        path.addRect(bx + inner - 9f, spring - 7f, bx + outer + 9f, spring + 9f, Path.Direction.CW);
        fill.setColor(body);
        c.drawPath(path, fill);
        // the flank of each pillar that faces the light
        fill.setColor(facet);
        if (lightX >= 0f) {
            c.drawRect(bx - inner - 10f, spring + 9f, bx - inner, foot, fill);
            c.drawRect(bx + outer - 10f, spring + 9f, bx + outer, foot, fill);
        } else {
            c.drawRect(bx - outer, spring + 9f, bx - outer + 10f, foot, fill);
            c.drawRect(bx + inner, spring + 9f, bx + inner + 10f, foot, fill);
        }
        // Broken snow cornices soften the dressed stone.
        snowCrown(c, bx, spring, outer);
        // keystone lantern
        final float ky = spring - outer + 18f;
        final float flicker = 0.88f + 0.12f * (float) Math.sin(time * 3.1f + k);
        if (lit > 0.03f) {
            drawGlow(c, env.lampGlow, bx, ky, 92f, 0.8f * lit * flicker);
        }
        path.rewind();
        path.moveTo(bx, ky - 11f);
        path.lineTo(bx + 7f, ky);
        path.lineTo(bx, ky + 11f);
        path.lineTo(bx - 7f, ky);
        path.close();
        fill.setColor(EnvironmentPalette.lerpColor(facet, env.color[EnvironmentPalette.LIGHT], lit));
        c.drawPath(path, fill);
        // a single ribbon tied under the keystone streams in the wind
        drawStreamer(c, bx - 10f, spring - inner + 2f, 9f, time, k);
    }

    private void snowCrown(Canvas c, float x, float y, float radius) {
        float top = y - radius;
        path.rewind();
        path.moveTo(x - radius * 0.79f, top + radius * 0.39f);
        path.cubicTo(x - radius * 0.42f, top - 14f, x + radius * 0.34f, top - 20f,
                x + radius * 0.76f, top + radius * 0.36f);
        path.quadTo(x + radius * 0.54f, top + 15f, x + radius * 0.41f, top + 18f);
        path.quadTo(x + 3f, top - 2f, x - radius * 0.24f, top + 10f);
        path.lineTo(x - radius * 0.25f, top + 15f);
        path.lineTo(x - radius * 0.30f, top + 12f);
        path.close();
        fill.setColor(EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.TERRAIN],
                env.color[EnvironmentPalette.MID], 0.18f));
        c.drawPath(path, fill);
    }

    private void drawBeacon(Canvas c, float bx, float by, int body, int facet, float lit, float time, int k) {
        final float top = by - 236f;
        final float foot = by + 26f;
        path.rewind();
        path.moveTo(bx - 25f, foot);
        path.lineTo(bx - 15f, top);
        path.lineTo(bx + 15f, top);
        path.lineTo(bx + 25f, foot);
        path.close();
        path.addRect(bx - 25f, top - 11f, bx + 25f, top, Path.Direction.CW);
        path.addRect(bx - 13f, top - 46f, bx + 13f, top - 11f, Path.Direction.CW);
        path.moveTo(bx - 21f, top - 46f);
        path.lineTo(bx, top - 84f);
        path.lineTo(bx + 21f, top - 46f);
        path.close();
        fill.setColor(body);
        c.drawPath(path, fill);
        stroke.setColor(body);
        stroke.setStrokeWidth(3f);
        c.drawLine(bx, top - 84f, bx, top - 106f, stroke);
        // lit flank of the shaft
        final float dir = lightX >= 0f ? 1f : -1f;
        path.rewind();
        path.moveTo(bx + dir * 25f, foot);
        path.lineTo(bx + dir * 15f, top);
        path.lineTo(bx + dir * 7f, top);
        path.lineTo(bx + dir * 15f, foot);
        path.close();
        fill.setColor(facet);
        c.drawPath(path, fill);
        fill.setColor(EnvironmentPalette.lerpColor(facet, env.color[EnvironmentPalette.TERRAIN], 0.62f));
        path.rewind();
        path.moveTo(bx - 22f, top - 45f);
        path.lineTo(bx - 1f, top - 86f);
        path.lineTo(bx + 21f, top - 45f);
        path.lineTo(bx + 8f, top - 54f);
        path.lineTo(bx, top - 71f);
        path.close();
        c.drawPath(path, fill);
        c.drawRoundRect(bx + 12f, top - 14f, bx + 27f, top - 9f, 2f, 2f, fill);
        c.drawRoundRect(bx - 26f, top - 13f, bx - 12f, top - 9f, 2f, 2f, fill);
        // lantern room and window slits
        final float flicker = 0.85f + 0.15f * (float) Math.sin(time * 2.3f + k);
        if (lit > 0.03f) {
            drawGlow(c, env.lampGlow, bx, top - 28f, 140f, 0.85f * lit * flicker);
        }
        fill.setColor(EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.LIGHT], lit));
        c.drawRect(bx - 7f, top - 40f, bx + 7f, top - 17f, fill);
        c.drawRect(bx - 2.5f, top + 60f, bx + 2.5f, top + 78f, fill);
        c.drawRect(bx - 2.5f, top + 132f, bx + 2.5f, top + 150f, fill);
    }

    /** Three slender posts with hanging lanterns that sway in the wind, marking the trail. */
    private void drawLanternPosts(Canvas c, float wx, float camX, float camY, int body,
                                  float lit, float time, int k) {
        final int glass = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.LIGHT], lit);
        for (int j = 0; j < 3; j++) {
            float ox = wx + (j - 1) * 150f;
            float x = ox - camX;
            float y = terrain.groundAt(ox) - camY;
            float h = 116f + 18f * FastRandom.hash(k * 3 + j);
            // post bending into a crook at the top
            stroke.setColor(body);
            stroke.setStrokeWidth(4f);
            path.rewind();
            path.moveTo(x, y + 8f);
            path.lineTo(x, y - h);
            path.quadTo(x, y - h - 22f, x - 20f, y - h - 16f);
            c.drawPath(path, stroke);
            // lantern on a short cord
            float swing = (2.5f + 7f * weather.wind)
                    * (float) Math.sin(time * 2.1f + 2f * weather.windTime + k + j * 1.3f);
            float lx = x - 20f + swing;
            float ly = y - h + 6f;
            stroke.setStrokeWidth(1.8f);
            c.drawLine(x - 20f, y - h - 16f, lx, ly - 9f, stroke);
            float flicker = 0.86f + 0.14f * (float) Math.sin(time * 3.4f + k + j * 1.7f);
            if (lit > 0.03f) {
                drawGlow(c, env.lampGlow, lx, ly, 58f, 0.85f * lit * flicker);
            }
            fill.setColor(body);
            c.drawRect(lx - 6.5f, ly - 10f, lx + 6.5f, ly - 7f, fill);
            fill.setColor(glass);
            c.drawRoundRect(lx - 5f, ly - 7f, lx + 5f, ly + 8f, 3f, 3f, fill);
        }
    }

    /**
     * A sun ring: a tall hoop of stone on a plinth with a lantern hanging in its centre. The sky,
     * the sun and the moon show through it as the rider passes.
     */
    private void drawSunRing(Canvas c, float bx, float by, int body, int facet, float lit, float time, int k) {
        final float r = 106f;
        final float band = 20f;
        final float cy = by - r - 36f;
        path.rewind();
        path.moveTo(bx - 56f, by + 26f);
        path.lineTo(bx - 36f, by - 46f);
        path.lineTo(bx + 36f, by - 46f);
        path.lineTo(bx + 56f, by + 26f);
        path.close();
        fill.setColor(body);
        c.drawPath(path, fill);
        stroke.setColor(body);
        stroke.setStrokeWidth(band);
        c.drawCircle(bx, cy, r - band * 0.5f, stroke);
        // the rim that faces the light
        stroke.setColor(facet);
        stroke.setStrokeWidth(5f);
        c.drawArc(bx - r + 2.5f, cy - r + 2.5f, bx + r - 2.5f, cy + r - 2.5f,
                lightX >= 0f ? -78f : 102f, 156f, false, stroke);
        snowCrown(c, bx, cy, r);
        // lantern hanging from the crown of the ring, swaying in the wind
        final float swing = (3f + 9f * weather.wind)
                * (float) Math.sin(time * 1.7f + 2f * weather.windTime + k);
        final float lx = bx + swing;
        final float ly = cy + 4f;
        stroke.setColor(body);
        stroke.setStrokeWidth(2f);
        c.drawLine(bx, cy - r + band, lx, ly - 10f, stroke);
        final float flicker = 0.88f + 0.12f * (float) Math.sin(time * 3.1f + k);
        if (lit > 0.03f) {
            drawGlow(c, env.lampGlow, lx, ly, 104f, 0.85f * lit * flicker);
        }
        fill.setColor(body);
        c.drawRect(lx - 8f, ly - 12f, lx + 8f, ly - 8f, fill);
        fill.setColor(EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.LIGHT], lit));
        c.drawRoundRect(lx - 6f, ly - 8f, lx + 6f, ly + 10f, 3.5f, 3.5f, fill);
    }

    /** A ribbon of six tapering segments streaming to the left; wilder in strong wind. */
    private void drawStreamer(Canvas c, float x, float y, float seg, float time, float phase) {
        final float gust = weather.wind;
        stroke.setColor(env.color[EnvironmentPalette.SCARF]);
        float px = x;
        float py = y;
        for (int j = 1; j <= 6; j++) {
            float nx = x - j * seg;
            float ny = y + j * (1.4f + 2.4f * (1f - gust))
                    + (float) Math.sin(time * 7.5f + 4f * weather.windTime - j * 0.9f + phase)
                    * (1.3f * j) * (0.7f + gust);
            stroke.setStrokeWidth(6.5f - j * 0.7f);
            c.drawLine(px, py, nx, ny, stroke);
            px = nx;
            py = ny;
        }
    }

    // ------------------------------------------------------------------ ramps and small details

    /** Launch ramps: a curved plank deck on braced supports with a snow-dusted top edge. */
    private void drawRamps(Canvas c, float camX, float camY, float left, float right, float time) {
        final int wood = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.MID], 0.30f);
        for (int r = 0; r < TerrainGenerator.MAX_RAMPS; r++) {
            float x0 = terrain.rampX0[r];
            float x1 = terrain.rampX1[r];
            if (x1 < left || x0 > right) {
                continue;
            }
            float len = x1 - x0;
            // supports and diagonal braces
            stroke.setColor(wood);
            stroke.setStrokeWidth(5.5f);
            float prevX = 0f, prevBase = 0f;
            for (int j = 0; j < 4; j++) {
                float xs = x0 + len * (0.4f + 0.2f * j);
                float topY = terrain.heightAt(xs) - camY;
                float baseY = terrain.groundAt(xs) + 8f - camY;
                c.drawLine(xs - camX, topY, xs - camX, baseY, stroke);
                if (j > 0) {
                    c.drawLine(prevX - camX, prevBase, xs - camX, topY + 4f, stroke);
                }
                prevX = xs;
                prevBase = baseY;
            }
            // deck: dark planks with a bright snow-dusted top edge
            float px = x0 - camX;
            float py = terrain.heightAt(x0) - camY;
            for (int j = 1; j <= 12; j++) {
                float xs = x0 + len * j / 12f;
                float nx = xs - camX;
                float ny = terrain.heightAt(xs) - camY;
                stroke.setColor(wood);
                stroke.setStrokeWidth(11f);
                c.drawLine(px, py + 4f, nx, ny + 4f, stroke);
                stroke.setColor(env.color[EnvironmentPalette.RIM]);
                stroke.setStrokeWidth(4f);
                c.drawLine(px, py - 1f, nx, ny - 1f, stroke);
                px = nx;
                py = ny;
            }
        }
    }

    /**
     * Light, unmistakably harmless details on the snow: swaying frost grass, twinkling glints and,
     * about once in 700 m, a slim wind pole with a streamer. Nothing here resembles a crystal.
     */
    private void drawSurfaceDetails(Canvas c, float camX, float camY, float left, float right, float time) {
        final float cell = 140f;
        final int dark = env.color[EnvironmentPalette.SILHOUETTE];
        final int blade = EnvironmentPalette.withAlpha(EnvironmentPalette.lerpColor(
                dark, env.color[EnvironmentPalette.HAZE], 0.42f), 195);
        final int glint = env.color[EnvironmentPalette.RIM];
        int k0 = (int) Math.floor(left / cell);
        int k1 = (int) Math.floor(right / cell);
        for (int k = k0; k <= k1; k++) {
            int seed = terrain.scenerySeed + k;
            float tw = (float) Math.sin(time * 2.1f + k * 2.3f);
            if (tw > 0.74f) {
                float gx = k * cell + FastRandom.hash(seed * 13 + 1) * cell;
                if (terrain.gapAt(gx) < 0) {
                    float gy = terrain.groundAt(gx) + 10f + FastRandom.hash(seed * 29 + 5) * 26f;
                    float sz = 2.5f * (tw - 0.74f) / 0.26f;
                    fill.setColor(EnvironmentPalette.withAlpha(glint, (int) (180f * lightPower)));
                    c.drawCircle(gx - camX, gy - camY, sz, fill);
                }
            }
            float h = FastRandom.hash(seed * 31 + 7);
            if (h < 0.70f) {
                continue;
            }
            float wx = k * cell + FastRandom.hash(seed * 17 + 3) * cell * 0.8f;
            if (terrain.gapNear(wx - 40f, wx + 40f) || terrain.rampAt(wx) >= 0) {
                continue;
            }
            float bx = wx - camX;
            float by = terrain.groundAt(wx) - camY;
            if (h < 0.99f) {
                float sway = (3f + 5f * weather.wind) * (float) Math.sin(time * 2.4f + k) - 9f * weather.wind;
                int stems = 3 + (int) (6f * FastRandom.hash(seed * 19));
                path.rewind();
                for (int j = 0; j < stems; j++) {
                    float offset = 23f * (FastRandom.hash(seed + j * 37) - 0.5f);
                    float length = 5f + 17f * FastRandom.hash(seed * 23 - j);
                    float x = bx + offset;
                    float y = terrain.groundAt(wx + offset) - camY;
                    float tip = x + sway * length / 18f + offset * 0.6f;
                    path.moveTo(x - 0.9f, y + 1f);
                    path.quadTo(x - 1f, y - 0.66f * length, tip, y - length);
                    path.quadTo(x + 1f, y - 0.52f * length, x + 0.9f, y + 1f);
                    path.close();
                }
                fill.setColor(blade);
                c.drawPath(path, fill);
            } else {
                float topY = by - 62f - 14f * FastRandom.hash(k * 7 + 11);
                stroke.setColor(dark);
                stroke.setStrokeWidth(3f);
                c.drawLine(bx, by + 4f, bx, topY, stroke);
                drawStreamer(c, bx, topY + 3f, 9f, time, k);
            }
        }
    }

    private void drawUpdrafts(Canvas c, float camX, float camY, float left, float right,
                              float top, float bottom, float time) {
        stroke.setStrokeWidth(6f);
        stroke.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.RIM], 42));
        for (int u = 0; u < WorldObjects.MAX_UPDRAFTS; u++) {
            if (!objs.upActive[u]) {
                continue;
            }
            float ux = objs.upX[u];
            float half = objs.upHalf[u];
            if (ux + half < left || ux - half > right) {
                continue;
            }
            float y1 = Math.min(objs.upBase[u], bottom);
            float y0 = Math.max(objs.upBase[u] - WorldObjects.UPDRAFT_HEIGHT, top);
            if (y1 <= y0) {
                continue;
            }
            for (int l = 0; l < 4; l++) {
                float lx = ux + (l - 1.5f) * half * 0.5f;
                path.rewind();
                float yy = (float) Math.floor(y1 / 48f) * 48f;
                boolean first = true;
                for (; yy >= y0; yy -= 48f) {
                    float wob = 16f * (float) Math.sin(yy * 0.012f + time * 4.2f + l * 1.7f + u);
                    if (first) {
                        path.moveTo(lx + wob - camX, yy - camY);
                        first = false;
                    } else {
                        path.lineTo(lx + wob - camX, yy - camY);
                    }
                }
                c.drawPath(path, stroke);
            }
        }
    }

    // ------------------------------------------------------------------ gameplay objects

    /**
     * Rope lines: a taut rope between two wooden posts that the rider can land on and grind.
     * Tassels sway under it, a lantern on each post is lit from dusk, and a pale highlight keeps
     * the rope readable against a dark sky. (The pools and the physics call these "rails".)
     */
    private void drawRails(Canvas c, float camX, float camY, float left, float right, float time) {
        final int wood = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.MID], 0.30f);
        final int rope = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.MID], 0.12f);
        final int shine = EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.RIM], 150);
        final float lit = env.lights;
        final int glass = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.SILHOUETTE],
                env.color[EnvironmentPalette.LIGHT], lit);
        for (int r = 0; r < WorldObjects.MAX_RAILS; r++) {
            if (!objs.railActive[r] || objs.railX1[r] < left - 80f || objs.railX0[r] > right + 80f) {
                continue;
            }
            final float x0 = objs.railX0[r] - camX;
            final float y0 = objs.railY0[r] - camY;
            final float x1 = objs.railX1[r] - camX;
            final float y1 = objs.railY1[r] - camY;
            // a post with a guy rope and a lantern at each end
            for (int e = 0; e < 2; e++) {
                final float wx = e == 0 ? objs.railX0[r] : objs.railX1[r];
                if (terrain.gapAt(wx) >= 0) {
                    continue;
                }
                final float px = wx - camX;
                final float top = (e == 0 ? y0 : y1) - 20f;
                final float foot = terrain.groundAt(wx) + 3f - camY;
                final float out = e == 0 ? -1f : 1f;
                stroke.setColor(wood);
                if (terrain.gapAt(wx + out * 54f) < 0) {
                    stroke.setStrokeWidth(2.2f);
                    c.drawLine(px, top + 10f, px + out * 54f,
                            terrain.groundAt(wx + out * 54f) + 2f - camY, stroke);
                }
                stroke.setStrokeWidth(7f);
                c.drawLine(px, foot, px, top, stroke);
                final float flicker = 0.86f + 0.14f * (float) Math.sin(time * 3.3f + r * 2.1f + e);
                if (lit > 0.03f) {
                    drawGlow(c, env.lampGlow, px, top - 9f, 46f, 0.85f * lit * flicker);
                }
                fill.setColor(wood);
                c.drawRect(px - 7f, top - 19f, px + 7f, top - 16f, fill);
                fill.setColor(glass);
                c.drawRoundRect(px - 5f, top - 16f, px + 5f, top - 2f, 3f, 3f, fill);
            }
            // the rope itself, with a pale highlight along its upper edge
            stroke.setColor(rope);
            stroke.setStrokeWidth(4f);
            c.drawLine(x0, y0, x1, y1, stroke);
            stroke.setColor(shine);
            stroke.setStrokeWidth(1.4f);
            c.drawLine(x0, y0 - 1.6f, x1, y1 - 1.6f, stroke);
            // tassels
            final float len = objs.railX1[r] - objs.railX0[r];
            final int count = (int) (len / 120f);
            stroke.setColor(rope);
            stroke.setStrokeWidth(2f);
            for (int j = 1; j <= count; j++) {
                final float u = j / (float) (count + 1);
                final float tx = x0 + (x1 - x0) * u;
                final float ty = y0 + (y1 - y0) * u;
                final float drop = 9f + 9f * FastRandom.hash(j * 31 + r * 7);
                final float sway = (2f + 7f * weather.wind) * (float) Math.sin(time * 2.6f + j * 1.7f + r)
                        - 5f * weather.wind;
                c.drawLine(tx, ty + 2f, tx + sway, ty + 2f + drop, stroke);
            }
        }
    }

    // Sink each facet into the slope. The same snow edge that supports the board
    // masks the roots, even on the steepest part of a downhill.
    private void drawCrystals(Canvas c, float camX, float camY, float left, float right, float time) {
        final int color = env.color[EnvironmentPalette.CRYSTAL];
        final int dark = EnvironmentPalette.lerpColor(color, env.color[EnvironmentPalette.SILHOUETTE], 0.55f);
        final int ice = EnvironmentPalette.lerpColor(color, env.color[EnvironmentPalette.RIM], 0.65f);
        for (int i = 0; i < WorldObjects.MAX_CRYSTALS; i++) {
            final float wx = objs.cryX[i];
            if (!objs.cryActive[i] || wx < left || wx > right) {
                continue;
            }
            final float x = wx - camX;
            final float y = objs.cryY[i] - camY;
            final float h = objs.cryH[i];
            final float s = objs.crySeed[i];
            final float tip = x + WorldObjects.crystalTipOffset(s);
            final float ly = terrain.groundAt(wx - 29f) - camY;
            final float ry = terrain.groundAt(wx + 29f) - camY;
            final float pulse = 0.5f + 0.5f * (float) Math.sin(time * 3f + s * 20f);
            drawGlow(c, env.tealGlow, x, y - h * 0.56f, h, 0.27f + 0.21f * pulse);

            crystalShard(c, x - 17f, ly + 10f, 12f, x + WorldObjects.crystalSideOffset(s, false),
                    y - WorldObjects.crystalSideHeight(h, s, false), color, dark, ice);
            crystalShard(c, x + 17f, ry + 10f, 12f, x + WorldObjects.crystalSideOffset(s, true),
                    y - WorldObjects.crystalSideHeight(h, s, true), color, dark, ice);
            crystalShard(c, x - 1f, y + 18f, 17f, tip, y - h, color, dark, ice);
            drawGlow(c, env.orbGlow, tip, y - h, 14f + 8f * pulse, 0.42f * pulse);

            // A short shadow across the snow, with two small drifts over the feet.
            final float reach = -lightX * h * 0.67f;
            treeShadows.moveTo(x - 28f, ly);
            treeShadows.lineTo(x + 28f, ry);
            float depth = terrain.groundAt(wx + reach) - camY + 6f + 9f * lightPower;
            treeShadows.lineTo(x + 17f + reach * 0.6f, (ry + depth) * 0.5f);
            treeShadows.lineTo(x + reach, depth);
            treeShadows.lineTo(x - 15f + reach * 0.5f, (ly + depth) * 0.5f + 1f);
            treeShadows.close();
            path.rewind();
            path.moveTo(x - 34f, ly + 6f);
            path.quadTo(x - 26f, ly - 12f, x - 4f, y - 1f);
            path.quadTo(x + 8f, y - 9f, x + 31f, ry + 2f);
            path.lineTo(x, y + 13f);
            path.close();
            fill.setColor(env.color[EnvironmentPalette.TERRAIN]);
            c.drawPath(path, fill);
        }
    }

    private void crystalShard(Canvas c, float x, float y, float w, float tx, float ty,
                              int color, int dark, int ice) {
        final float left = x + (tx - x) * 0.7f - w * 0.83f;
        final float right = left + w * 1.6f;
        final float shoulder = ty + (y - ty) * 0.28f;
        final float ridge = left + w * 0.66f;
        path.rewind();
        path.moveTo(x - w, y);
        path.lineTo(left, shoulder);
        path.lineTo(tx, ty);
        path.lineTo(right, shoulder - 4f);
        path.lineTo(x + w, y);
        fill.setColor(dark);
        c.drawPath(path, fill);
        stroke.setColor(ice);
        stroke.setStrokeWidth(1.5f);
        c.drawPath(path, stroke);

        path.rewind();
        path.moveTo(tx, ty);
        path.lineTo(ridge, shoulder + 6f);
        path.lineTo(x - 3f, y);
        path.lineTo(lightX > 0f ? x + w : x - w, y);
        path.lineTo(lightX > 0f ? right : left, lightX > 0f ? shoulder - 4f : shoulder);
        path.close();
        fill.setColor(color);
        c.drawPath(path, fill);

        path.rewind();
        path.moveTo(left, shoulder);
        path.lineTo(tx, ty);
        path.lineTo(right, shoulder - 4f);
        path.lineTo(ridge, shoulder + 6f);
        path.close();
        fill.setColor(ice);
        c.drawPath(path, fill);
        stroke.setColor(EnvironmentPalette.withAlpha(ice, 152));
        c.drawLine(ridge, shoulder + 6f, x - 3f, y, stroke);
    }

    private void drawOrbs(Canvas c, float camX, float camY, float left, float right, float time) {
        for (int i = 0; i < WorldObjects.MAX_ORBS; i++) {
            if (!objs.orbActive[i] || objs.orbX[i] < left || objs.orbX[i] > right) {
                continue;
            }
            float ox = objs.orbX[i] - camX;
            float oy = objs.orbY[i] - camY + 5f * (float) Math.sin(time * 3.2f + objs.orbPhase[i]);
            if (objs.orbType[i] == WorldObjects.ORB_MAGNET) {
                drawGlow(c, env.goldGlow, ox, oy, 54f, 1f);
                stroke.setColor(0xFFFFE08A);
                stroke.setStrokeWidth(7f);
                c.drawArc(ox - 13f, oy - 13f, ox + 13f, oy + 13f, 0f, 180f, false, stroke);
                c.drawLine(ox - 13f, oy, ox - 13f, oy - 12f, stroke);
                c.drawLine(ox + 13f, oy, ox + 13f, oy - 12f, stroke);
                stroke.setColor(0xFFFFFFFF);
                c.drawLine(ox - 13f, oy - 13f, ox - 13f, oy - 16f, stroke);
                c.drawLine(ox + 13f, oy - 13f, ox + 13f, oy - 16f, stroke);
            } else if (objs.orbType[i] == WorldObjects.ORB_HOVER) {
                // Zephyr Crest: two stacked wing chevrons in a teal halo.
                drawGlow(c, env.tealGlow, ox, oy, 56f, 1f);
                stroke.setColor(0xFFFFFFFF);
                stroke.setStrokeWidth(5f);
                c.drawLine(ox - 17f, oy + 2f, ox, oy - 11f, stroke);
                c.drawLine(ox, oy - 11f, ox + 17f, oy + 2f, stroke);
                stroke.setColor(0xFF7CFFF0);
                c.drawLine(ox - 12f, oy + 13f, ox, oy + 3f, stroke);
                c.drawLine(ox, oy + 3f, ox + 12f, oy + 13f, stroke);
            } else if (objs.orbType[i] == WorldObjects.ORB_WISP) {
                // Light wisp: a small golden flame that flickers and darts about.
                float wy = oy + 7f * (float) Math.sin(time * 6.5f + objs.orbPhase[i] * 3f);
                float flick = 0.75f + 0.25f * (float) Math.sin(time * 17f + objs.orbPhase[i] * 7f);
                drawGlow(c, env.goldGlow, ox, wy, 26f * flick, 0.8f);
                path.rewind();
                path.moveTo(ox, wy - 15f * flick);
                path.quadTo(ox + 9f, wy - 2f, ox, wy + 8f);
                path.quadTo(ox - 9f, wy - 2f, ox, wy - 15f * flick);
                path.close();
                fill.setColor(0xFFFFF3C4);
                c.drawPath(path, fill);
            } else {
                // energy sphere: a small golden coin-like orb
                drawGlow(c, env.goldGlow, ox, oy, 27f + 4f * (float) Math.sin(time * 5f + objs.orbPhase[i]), 1f);
                fill.setColor(0xFFFFD86B);
                c.drawCircle(ox, oy, 8f, fill);
                fill.setColor(0xFFFFF3C4);
                c.drawCircle(ox - 2f, oy - 2f, 3.4f, fill);
            }
        }
    }

    // ------------------------------------------------------------------ rider

    private void drawTrail(Canvas c, float camX, float camY, float flowGlow) {
        final float dash = player.ragdoll ? 0f : clamp01(player.dashTime * 2.5f);
        float strength = Math.max(Math.max(env.night * 0.24f * player.airPose, flowGlow), dash);
        int count = player.trailCount;
        if (strength < 0.03f || count < 2) {
            return;
        }
        int color = flowGlow >= strength ? 0xFFFFD86B
                : (dash >= strength ? env.color[EnvironmentPalette.RIM] : env.color[EnvironmentPalette.ACCENT]);
        final int n = Player.TRAIL_POINTS;
        int idx = (player.trailHead - count + n) % n;
        path.rewind();
        path.moveTo(player.trailX[idx] - camX, player.trailY[idx] - camY);
        for (int j = 1; j < count; j++) {
            idx = (idx + 1) % n;
            float width = j * 4f / count;
            path.lineTo(player.trailX[idx] - camX, player.trailY[idx] - camY - width);
        }
        for (int j = count - 1; j >= 0; j--) {
            float width = j * 4f / count;
            path.lineTo(player.trailX[idx] - camX, player.trailY[idx] - camY + width);
            idx = (idx + n - 1) % n;
        }
        path.close();
        fill.setColor(EnvironmentPalette.withAlpha(color, (int) (strength * 110f)));
        c.drawPath(path, fill);
    }

    private int scarfColor() {
        int color = player.scarfColor != 0 ? player.scarfColor : env.color[EnvironmentPalette.SCARF];
        return EnvironmentPalette.lerpColor(color, 0xFFFFE08A, player.scarfGlow * 0.85f);
    }

    private void drawScarf(Canvas c, float camX, float camY, float alpha) {
        stroke.setColor(scarfColor());
        final int n = Player.SCARF_NODES;
        float x0 = player.scarfPrevX[0] + (player.scarfX[0] - player.scarfPrevX[0]) * alpha - camX;
        float y0 = player.scarfPrevY[0] + (player.scarfY[0] - player.scarfPrevY[0]) * alpha - camY;
        for (int i = 1; i < n; i++) {
            float x1 = player.scarfPrevX[i] + (player.scarfX[i] - player.scarfPrevX[i]) * alpha - camX;
            float y1 = player.scarfPrevY[i] + (player.scarfY[i] - player.scarfPrevY[i]) * alpha - camY;
            stroke.setStrokeWidth(9.5f - 6f * i / (float) n);
            c.drawLine(x0, y0, x1, y1, stroke);
            x0 = x1;
            y0 = y1;
        }
    }

    private void drawPlayer(Canvas c, float x, float y, float angle, float wing, float flowGlow,
                            boolean shield, float time) {
        matrix.reset();
        matrix.setTranslate(x, y);
        matrix.preRotate(angle * 57.29578f);
        c.save();
        c.concat(matrix);
        if (player.hoverLift > 2f) {
            // cushion of light under the hovering board
            c.save();
            c.scale(1f, 0.4f);
            drawGlow(c, env.tealGlow, 0f, 40f, 62f, player.hoverLift / 48f);
            c.restore();
        }
        c.scale(player.bodyScale, player.bodyScale);
        if (player.ragdoll) {
            // the pivot is the centre of mass, not the board
            c.translate(0f, 34f);
        }

        if (flowGlow > 0.01f) {
            float pulse = 0.85f + 0.15f * (float) Math.sin(time * 9f);
            drawGlow(c, env.goldGlow, 0f, -34f, 120f * pulse, flowGlow);
            drawGlow(c, env.tealGlow, 0f, -34f, 70f, flowGlow * 0.8f);
        }
        if (shield) {
            stroke.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.ACCENT],
                    (int) (150f + 70f * (float) Math.sin(time * 6f))));
            stroke.setStrokeWidth(3.5f);
            c.drawCircle(0f, -34f, 54f, stroke);
            fill.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.ACCENT], 26));
            c.drawCircle(0f, -34f, 54f, fill);
        }

        // ---- dash after a landed trick: a bow wave of air ahead of the rider ----
        final float dash = player.ragdoll ? 0f : clamp01(player.dashTime * 2.5f);
        if (dash > 0.02f) {
            final int air = env.color[EnvironmentPalette.RIM];
            stroke.setColor(EnvironmentPalette.withAlpha(air, (int) (215f * dash)));
            stroke.setStrokeWidth(3.2f);
            c.drawArc(14f, -74f, 62f, 8f, -62f, 124f, false, stroke);
            stroke.setColor(EnvironmentPalette.withAlpha(air, (int) (115f * dash)));
            stroke.setStrokeWidth(2.2f);
            c.drawArc(32f, -66f, 78f, 0f, -52f, 104f, false, stroke);
        }

        // ---- energy wing ----
        if (wing > 0.03f) {
            int wingColor = EnvironmentPalette.lerpColor(env.color[EnvironmentPalette.ACCENT], 0xFFFFD86B, flowGlow * 0.6f);
            c.save();
            c.translate(0f, -46f);
            c.scale(wing, 0.35f + 0.65f * wing);
            path.rewind();
            path.moveTo(0f, 0f);
            path.lineTo(-98f, -54f);
            path.lineTo(-72f, -16f);
            path.lineTo(-116f, 6f);
            path.lineTo(-62f, 16f);
            path.lineTo(-10f, 13f);
            path.close();
            path.moveTo(6f, 2f);
            path.lineTo(62f, -30f);
            path.lineTo(46f, 4f);
            path.lineTo(10f, 11f);
            path.close();
            fill.setColor(EnvironmentPalette.withAlpha(wingColor, 130));
            c.drawPath(path, fill);
            stroke.setColor(0xD8FFFFFF);
            stroke.setStrokeWidth(2.2f);
            c.drawPath(path, stroke);
            stroke.setColor(EnvironmentPalette.withAlpha(wingColor, 220));
            c.drawLine(0f, 0f, -98f, -54f, stroke);
            c.drawLine(-10f, 8f, -116f, 6f, stroke);
            c.restore();
        }

        final int body = env.color[EnvironmentPalette.SILHOUETTE];
        if (!player.boardLoose) {
            drawBoard(c, body);
        }

        // ---- articulated body: joints come from the spring-driven rig in Player ----
        final float hipX = player.hipX, hipY = player.hipY;
        final float shX = player.shoulderX, shY = player.shoulderY;
        final float k = player.crouch;
        final float tuck = player.tuck;
        final float air = player.airPose;
        float backFootX = -12f, backFootY = -7f, frontFootX = 13f, frontFootY = -8f;
        // Rag-doll secondary motion: limbs lag behind the spin and are flung outwards by it.
        float lag = -player.angVel * 0.07f;
        if (lag > 0.9f) {
            lag = 0.9f;
        } else if (lag < -0.9f) {
            lag = -0.9f;
        }
        float fling = (player.angVel < 0f ? -player.angVel : player.angVel) / 9f;
        if (fling > 1f) {
            fling = 1f;
        }
        final float lagC = (float) Math.cos(lag), lagS = (float) Math.sin(lag);
        if (player.ragdoll) {
            float lx = -6f - 9f * fling, ly = 25f;
            backFootX = hipX + lx * lagC - ly * lagS;
            backFootY = hipY + lx * lagS + ly * lagC;
            lx = 7f + 10f * fling;
            ly = 24f;
            frontFootX = hipX + lx * lagC - ly * lagS;
            frontFootY = hipY + lx * lagS + ly * lagC;
        }
        final float backKneeX = (backFootX + hipX) * 0.5f + 4f + 7f * k;
        final float backKneeY = (backFootY + hipY) * 0.5f - 1f;
        final float frontKneeX = (frontFootX + hipX) * 0.5f + 6f + 8f * k;
        final float frontKneeY = (frontFootY + hipY) * 0.5f - 1f;

        int reflected = EnvironmentPalette.lerpColor(body, env.color[EnvironmentPalette.MID], 0.34f);
        stroke.setColor(reflected);
        stroke.setStrokeWidth(7.8f);
        c.drawLine(frontFootX, frontFootY, frontKneeX, frontKneeY, stroke);
        c.drawLine(frontKneeX, frontKneeY, hipX, hipY, stroke);
        stroke.setColor(body);
        c.drawLine(backFootX, backFootY, backKneeX, backKneeY, stroke);
        c.drawLine(backKneeX, backKneeY, hipX, hipY, stroke);
        stroke.setStrokeWidth(6f);
        c.drawLine(backFootX - 2f, backFootY, backFootX + 5f, backFootY, stroke);
        c.drawLine(frontFootX - 2f, frontFootY, frontFootX + 5f, frontFootY, stroke);

        // Wind lifts the back of the jacket. The hem follows the hips through a tuck.
        float hem = 2f * (float) Math.sin(time * 8f) + 3f * air;
        path.rewind();
        path.moveTo(hipX - 12f, hipY + 4f - hem);
        path.quadTo(hipX - 6f, hipY - 16f, shX - 6f, shY - 2f);
        path.quadTo(shX, shY - 8f, shX + 7f, shY - 2f);
        path.lineTo(hipX + 7f, hipY + 4f);
        path.quadTo(hipX - 3f, hipY + 7f, hipX - 12f, hipY + 4f - hem);
        fill.setColor(body);
        c.drawPath(path, fill);

        // hands: blend ground swing -> balancing in the air -> tucked to the knees -> wing grip
        float swing = (float) Math.sin(time * 7f);
        float backHandX = shX - 13f - 3f * swing, backHandY = shY + 14f;
        float frontHandX = shX + 13f + 2f * swing, frontHandY = shY + 13f;
        float bal = (float) Math.sin(time * 9f);
        backHandX += (shX - 18f - backHandX) * air;
        backHandY += (shY - 5f + 4f * bal - backHandY) * air;
        frontHandX += (shX + 16f - frontHandX) * air;
        frontHandY += (shY - 8f - 3f * bal - frontHandY) * air;
        backHandX += (backKneeX - backHandX) * tuck;
        backHandY += (backKneeY - backHandY) * tuck;
        frontHandX += (frontKneeX - frontHandX) * tuck;
        frontHandY += (frontKneeY - frontHandY) * tuck;
        backHandX += (shX - 21f - backHandX) * wing;
        backHandY += (shY - 7f - backHandY) * wing;
        frontHandX += (shX + 17f - frontHandX) * wing;
        frontHandY += (shY + 4f - frontHandY) * wing;
        if (player.ragdoll) {
            float lx = -15f - 7f * fling, ly = -5f - 13f * fling;
            backHandX = shX + lx * lagC - ly * lagS;
            backHandY = shY + lx * lagS + ly * lagC;
            lx = 16f + 7f * fling;
            ly = -3f - 13f * fling;
            frontHandX = shX + lx * lagC - ly * lagS;
            frontHandY = shY + lx * lagS + ly * lagC;
        }
        stroke.setStrokeWidth(5.7f);
        float elbowX = (shX + backHandX) * 0.5f - 2f, elbowY = (shY + backHandY) * 0.5f + 3f;
        c.drawLine(shX, shY, elbowX, elbowY, stroke);
        c.drawLine(elbowX, elbowY, backHandX, backHandY, stroke);
        elbowX = (shX + frontHandX) * 0.5f + 1f;
        elbowY = (shY + frontHandY) * 0.5f + 3f;
        c.drawLine(shX, shY, elbowX, elbowY, stroke);
        c.drawLine(elbowX, elbowY, frontHandX, frontHandY, stroke);

        final float headX = player.headX, headY = player.headY;
        // A round insulated hood and a small sliver of sky reflected in the goggles.
        path.rewind();
        path.moveTo(headX - 11f, headY + 6f);
        path.cubicTo(headX - 12f, headY - 13f, headX + 6f, headY - 13f,
                headX + 9f, headY - 3f);
        path.lineTo(headX + 8f, headY + 5f);
        path.quadTo(headX, headY + 12f, headX - 11f, headY + 6f);
        fill.setColor(body);
        c.drawPath(path, fill);
        stroke.setColor(EnvironmentPalette.lerpColor(body, env.color[EnvironmentPalette.RIM], 0.65f));
        stroke.setStrokeWidth(2.3f);
        c.drawLine(headX + 4.5f, headY - 0.7f, headX + 8.4f, headY - 1.4f, stroke);
        stroke.setColor(scarfColor());
        stroke.setStrokeWidth(5f);
        c.drawLine(shX - 6f, shY - 4f, shX + 6f, shY - 1.5f, stroke);

        c.restore();
    }

    private void drawBoard(Canvas c, int body) {
        path.rewind();
        path.moveTo(-36f, -3f);
        path.quadTo(0f, 4f, 38f, -5f);
        path.lineTo(43f, -11f);
        path.quadTo(0f, -2f, -36f, -8f);
        path.close();
        fill.setColor(body);
        c.drawPath(path, fill);
        stroke.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.ACCENT], 200));
        stroke.setStrokeWidth(1.8f);
        c.drawLine(-32f, -3f, 36f, -5f, stroke);
    }

    /** The board after a crash: it has its own position and spin. */
    private void drawLooseBoard(Canvas c, float camX, float camY) {
        matrix.reset();
        matrix.setTranslate(player.boardX - camX, player.boardY - camY);
        matrix.preRotate(player.boardAngle * 57.29578f);
        c.save();
        c.concat(matrix);
        drawBoard(c, env.color[EnvironmentPalette.SILHOUETTE]);
        c.restore();
    }

    // ------------------------------------------------------------------ overlays

    private void drawPopups(Canvas c, float camX, float camY, float zoom) {
        for (int i = 0; i < WorldObjects.MAX_POPUPS; i++) {
            if (!objs.popActive[i]) {
                continue;
            }
            float k = objs.popLife[i] / WorldObjects.POPUP_LIFE;
            int alpha = (int) (255f * (k > 0.6f ? 1f : k / 0.6f));
            float pop = k > 0.86f ? 1f + 0.5f * (k - 0.86f) / 0.14f : 1f;
            text.setTextSize(30f * pop / zoom);
            buf.clear();
            if (objs.popLabel[i] >= 0) {
                buf.add(strings.get(objs.popLabel[i]));
            }
            if (objs.popValue[i] > 0) {
                if (objs.popLabel[i] >= 0) {
                    buf.add(' ');
                }
                buf.add('+').add(objs.popValue[i]);
            }
            float tx = objs.popX[i] - camX;
            float ty = objs.popY[i] - camY;
            text.setColor(EnvironmentPalette.withAlpha(0xFF10182C, alpha / 2));
            buf.draw(c, tx + 2f / zoom, ty + 2f / zoom, text);
            text.setColor(EnvironmentPalette.withAlpha(objs.popColor[i], alpha));
            buf.draw(c, tx, ty, text);
        }
    }

    /** Horizontal wind streaks at high speed and during Zenith Flow. */
    private void drawSpeedLines(Canvas c, float time, float strength) {
        final float loop = vw + 500f;
        stroke.setStrokeWidth(2.5f);
        for (int i = 0; i < 9; i++) {
            float m = time * (1500f + 260f * (i % 3)) + i * 377f;
            m -= loop * (float) Math.floor(m / loop);
            float x = vw + 200f - m;
            float y = vh * (0.08f + 0.86f * FastRandom.hash(i * 19 + 4));
            float len = 120f + 140f * FastRandom.hash(i * 7 + 9);
            stroke.setColor(EnvironmentPalette.withAlpha(env.color[EnvironmentPalette.RIM],
                    (int) (strength * (40f + 12f * (i % 4)))));
            c.drawLine(x, y, x + len, y, stroke);
        }
    }

    /** Only the tops of nearby trees pass the bottom edge. Keep the entire riding line clear. */
    private void drawForeground(Canvas c, float camX, float camY, float zoom, float time) {
        final float off = camX * 1.31f;
        final float cell = 1220f;
        final int k0 = (int) Math.floor((off - 380f) / cell);
        final int k1 = (int) Math.floor((off + vw + 380f) / cell);
        for (int k = k0; k <= k1; k++) {
            int q = k + terrain.scenerySeed;
            float density = FastRandom.hash(q * 11 + 3);
            if (density < 0.46f) {
                continue;
            }
            float x = k * cell + FastRandom.hash(q * 5 + 1) * 700f - off;
            for (int j = 0; j < (density > 0.72f ? 3 : 1); j++) {
                int key = q * 33 + j;
                float sx = x + j * 95f + FastRandom.hash(key + 3) * 60f;
                float wx = camX + (sx - vw * ANCHOR_X) / zoom;
                float ground = vh * ANCHOR_Y + (terrain.groundAt(wx) - camY) * zoom;
                float visible = Math.min(45f + 129f * FastRandom.hash(key + 4), vh - ground - 50f);
                if (visible <= 0f) {
                    continue;
                }
                // As the camera looks into a chasm, let the treetops slide out below the lip.
                for (int g = 0; g < TerrainGenerator.MAX_GAPS; g++) {
                    float distance = Math.max(terrain.gapX0[g] - wx, wx - terrain.gapX1[g]);
                    if (distance < 220f) {
                        visible *= clamp01((distance - 40f) / 180f);
                    }
                }
                if (visible > 0f) {
                    float h = 280f + 180f * FastRandom.hash(key + 5);
                    drawFir(c, sx, vh + h - visible, h, env.color[EnvironmentPalette.FORE], 0, key, time);
                }
            }
        }
        mist(c, vh - 170f, 170f, 0.34f + 0.30f * weather.fog);
    }
}
