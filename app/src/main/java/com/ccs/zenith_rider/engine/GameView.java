package com.ccs.zenith_rider.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

/**
 * SurfaceView hosting the game thread.
 *
 * The loop uses a fixed physics step (1/60 s) driven by a time accumulator and renders with the
 * leftover fraction as an interpolation factor. Buffer posting throttles the hardware Canvas.
 * Only the UI thread changes the render resolution. Touch and physics keep their coordinates.
 */
public final class GameView extends SurfaceView implements SurfaceHolder.Callback, Runnable {

    private static final float FIXED_TIMESTEP = GameEngine.FIXED_TIMESTEP;
    private static final int MAX_STEPS_PER_FRAME = 5;

    private final GameEngine engine;
    private final Object threadLock = new Object();
    private Thread thread;
    private volatile boolean running;
    private volatile boolean surfaceReady;
    private boolean resumed;
    private volatile int viewW, viewH;
    private boolean hardwareCanvas = true;
    private final PowerManager power;
    private volatile int frames;
    private volatile boolean paused;
    private int lastFrames, slowWindows, steadyWindows;
    private long lastSample;
    private int renderHeight;

    // A single long frame (e.g. an activity transition) should not change resolution.
    // At 1080p the two lighter modes shade 36% and 56% fewer pixels respectively.
    private final Runnable sampleLoad = new Runnable() {
        @Override
        public void run() {
            if (!resumed) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            int current = frames;
            float fps = (current - lastFrames) * 1000f / Math.max(1L, now - lastSample);
            if (surfaceReady && !paused && current != lastFrames && viewH > 720) {
                int heat = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? power.getCurrentThermalStatus() : 0;
                slowWindows = fps < 54f ? slowWindows + 1 : 0;
                steadyWindows = fps >= 58f && heat < PowerManager.THERMAL_STATUS_MODERATE
                        ? steadyWindows + 1 : 0;
                int next = renderHeight;
                if (heat >= PowerManager.THERMAL_STATUS_SEVERE) {
                    next = 720;
                } else if (slowWindows >= 2) {
                    next = renderHeight > 864 ? 864 : 720;
                } else if (heat >= PowerManager.THERMAL_STATUS_MODERATE) {
                    next = Math.min(renderHeight, 864);
                } else if (steadyWindows >= 20) {
                    next = renderHeight < 864 ? Math.min(viewH, 864) : viewH;
                }
                if (next != renderHeight) {
                    resizeBuffer(next);
                }
            } else {
                slowWindows = steadyWindows = 0;
            }
            lastFrames = current;
            lastSample = now;
            postDelayed(this, 1500L);
        }
    };

    public GameView(Context context, Runnable exitCallback) {
        super(context);
        power = context.getSystemService(PowerManager.class);
        engine = new GameEngine(context);
        engine.setExitCallback(exitCallback);
        getHolder().addCallback(this);
        setFocusable(true);
        setKeepScreenOn(true);
    }

    // ------------------------------------------------------------------ lifecycle

    public void onHostResume() {
        resumed = true;
        lastSample = SystemClock.uptimeMillis();
        lastFrames = frames;
        slowWindows = steadyWindows = 0;
        postDelayed(sampleLoad, 1500L);
        engine.onHostResume();
        startLoop();
    }

    public void onHostPause() {
        resumed = false;
        removeCallbacks(sampleLoad);
        stopLoop();
        engine.onHostPause();
    }

    /** Forwards the preview extras of the launch intent to the engine (see AGENTS.md). */
    public void debugAtmosphere(float cycle, int weatherKind, boolean demo) {
        engine.debugAtmosphere(cycle, weatherKind, demo);
    }

    public void onBackPressed() {
        engine.queueEvent(GameEngine.KEY_BACK, 0f, 0f);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            holder.getSurface().setFrameRate(60f, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);
        }
        surfaceReady = true;
        startLoop();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // A buffer resize must not rebuild the palette or relayout touch targets.
        if (getWidth() != viewW || getHeight() != viewH) {
            viewW = getWidth();
            viewH = getHeight();
            resizeBuffer(viewH);
        }
    }

    private void resizeBuffer(int height) {
        renderHeight = height;
        slowWindows = steadyWindows = 0;
        if (height == viewH) {
            getHolder().setSizeFromLayout();
        } else {
            getHolder().setFixedSize(Math.round((float) viewW * height / viewH), height);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        stopLoop();
    }

    private void startLoop() {
        synchronized (threadLock) {
            if (thread != null || !resumed || !surfaceReady) {
                return;
            }
            running = true;
            thread = new Thread(this, "ZenithGameLoop");
            thread.start();
        }
    }

    private void stopLoop() {
        Thread t;
        synchronized (threadLock) {
            running = false;
            t = thread;
            thread = null;
        }
        if (t != null) {
            try {
                t.join(1500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ------------------------------------------------------------------ input

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (engine.soundPanelOpen) {
                    return true;
                }
                // Fall through to preserve in-flight multi-touch jumps.
            case MotionEvent.ACTION_DOWN: {
                int idx = event.getActionIndex();
                engine.queueEvent(GameEngine.TOUCH_DOWN, event.getX(idx), event.getY(idx));
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (engine.soundPanelOpen) {
                    engine.queueEvent(GameEngine.TOUCH_MOVE, event.getX(), event.getY());
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                engine.queueEvent(GameEngine.TOUCH_CANCEL, 0f, 0f);
                return true;
            case MotionEvent.ACTION_UP: {
                engine.queueEvent(GameEngine.TOUCH_UP, event.getX(), event.getY());
                return true;
            }
            default:
                return true;
        }
    }

    // ------------------------------------------------------------------ game loop

    @Override
    public void run() {
        final SurfaceHolder holder = getHolder();
        long last = System.nanoTime();
        float accumulator = 0f;
        int knownW = 0, knownH = 0;

        while (running) {
            if (!surfaceReady || viewW == 0 || viewH == 0) {
                sleepQuietly(8L);
                last = System.nanoTime();
                continue;
            }
            int w = viewW, h = viewH;
            if (w != knownW || h != knownH) {
                knownW = w;
                knownH = h;
                engine.resize(w, h);
            }

            long now = System.nanoTime();
            float frame = (now - last) * 1e-9f;
            last = now;
            if (frame > 0.1f) {
                frame = 0.1f;
            }

            engine.processInput();

            accumulator += frame;
            int steps = 0;
            while (accumulator >= FIXED_TIMESTEP && steps < MAX_STEPS_PER_FRAME) {
                engine.update(FIXED_TIMESTEP);
                accumulator -= FIXED_TIMESTEP;
                steps++;
            }
            if (steps == MAX_STEPS_PER_FRAME && accumulator > FIXED_TIMESTEP) {
                accumulator = 0f;
            }
            float alpha = accumulator / FIXED_TIMESTEP;

            Canvas canvas = null;
            final Surface surface = holder.getSurface();
            try {
                if (hardwareCanvas) {
                    try {
                        canvas = surface.lockHardwareCanvas();
                    } catch (RuntimeException e) {
                        hardwareCanvas = false;
                    }
                }
                if (canvas == null && !hardwareCanvas) {
                    canvas = holder.lockCanvas();
                }
                if (canvas != null) {
                    engine.render(canvas, alpha);
                }
            } finally {
                if (canvas != null) {
                    try {
                        if (hardwareCanvas) {
                            surface.unlockCanvasAndPost(canvas);
                        } else {
                            holder.unlockCanvasAndPost(canvas);
                        }
                    } catch (RuntimeException ignored) {
                        // The surface disappeared while the frame was being drawn.
                    }
                }
            }
            if (canvas == null) {
                sleepQuietly(4L);
            } else {
                paused = engine.state == GameEngine.ST_PAUSE;
                frames++;
                if (paused && engine.idleOnPause()) {
                    last = System.nanoTime();
                }
            }
        }
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
