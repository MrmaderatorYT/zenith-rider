import com.ccs.zenith_rider.model.Player;
import com.ccs.zenith_rider.model.WorldObjects;
import com.ccs.zenith_rider.physics.PhysicsSystem;
import com.ccs.zenith_rider.physics.TerrainGenerator;

/** Standalone Java 17 regression checks using the game's actual fixed step and terrain. */
public final class CrystalContacts implements PhysicsSystem.Listener {
    private static final float X = 640f;
    private static final float DT = 1f / 60f;
    private final WorldObjects objects = new WorldObjects();
    private final TerrainGenerator terrain = new TerrainGenerator(objects);
    private final PhysicsSystem physics = new PhysicsSystem(terrain, objects);
    private final Player rider = new Player();
    private int hits, boosts, landings, kind;

    private void reset(float dx, float height, float vy) {
        objects.clear();
        float snow = terrain.heightAt(X);
        objects.spawnCrystal(X, snow, 80f, 0.5f);
        rider.reset(X + dx, snow - height);
        rider.grounded = false;
        rider.vx = 720f;
        rider.vy = vy;
        rider.shield = rider.flowActive = rider.smashCrystals = false;
        hits = boosts = landings = 0;
        kind = -1;
    }

    private static void check(boolean ok, String name) {
        if (!ok) {
            throw new AssertionError(name);
        }
    }

    private void rebound(String name) {
        float before = rider.vx;
        boolean shield = rider.shield;
        physics.step(rider, DT, false, false);
        check(!rider.dead && !rider.grounded && rider.vy < 0f && rider.vx > before, name);
        check(hits == 1 && boosts == 1 && kind == PhysicsSystem.SMASH_STOMP, name);
        check(rider.dashTime == PhysicsSystem.DASH_TIME && rider.shield == shield, name);
        physics.step(rider, DT, false, false);
        check(!rider.grounded && landings == 0 && hits == 1 && boosts == 1, name);
    }

    private void run() {
        terrain.reset(123);
        physics.setListener(this);
        reset(-6f, 85f, 320f);
        rebound("tip");
        reset(-38f, 83f, 250f);
        rebound("nose touching the centre tip");
        reset(-62f, 46f, -30f);
        rebound("nose touching the left tip");
        reset(-2f, 138f, 100f);
        rider.angle = (float) Math.PI;
        rebound("inverted rider with board above the crystal");
        reset(-42f, 24f, -560f);
        rebound("rising into side");
        reset(-40f, 3f, 1160f);
        rider.shield = true;
        rebound("landing in same step");
        reset(-40f, 40f, 120f);
        rider.dashTime = 0.4f;
        rebound("existing dash");
        reset(-5f, 65f, 140f);
        rider.flowActive = true;
        rebound("flow");
        reset(-4f, 73f, 100f);
        rider.hover = true;
        rider.hoverLift = 48f;
        rebound("airborne contact while hover is active");
        reset(-5f, 65f, 140f);
        rider.smashCrystals = true;
        rebound("heavy rider");
        reset(30f, 47f, -600f);
        rebound("exiting edge between frames");

        reset(-5f, 92f, 120f);
        physics.step(rider, DT, false, false);
        check(hits == 0 && !rider.dead, "clearance");
        reset(-42f, 51f, -640f);
        physics.step(rider, DT, false, false);
        check(hits == 0 && !rider.dead, "cleared outer shard before entering");
        for (int mode = 0; mode < 4; mode++) {
            reset(-36f, 0f, 0f);
            rider.grounded = true;
            rider.y = terrain.heightAt(rider.x);
            rider.shield = mode == 1;
            rider.dashTime = mode == 2 ? 0.4f : 0f;
            if (mode == 3) {
                rider.hover = true;
                rider.hoverLift = 48f;
            }
            physics.step(rider, DT, false, false);
            check(rider.dead == (mode == 0) && boosts == 0, "ground contact");
            check(mode != 1 || (kind == PhysicsSystem.SMASH_SHIELD && !rider.shield), "shield");
            check(mode != 2 || kind == PhysicsSystem.SMASH_DASH, "ground dash");
            check(mode != 3 || hits == 0, "hover");
        }
    }

    public static void main(String[] args) {
        new CrystalContacts().run();
        System.out.println("Crystal contacts passed");
    }

    @Override public void onCrystalSmashed(int index, int how) {
        objects.cryActive[index] = false;
        hits++;
        kind = how;
    }

    @Override public void onLand(int flips, float impact) { landings++; }
    @Override public void onTrickBoost() { boosts++; }
    @Override public void onJump() {}
    @Override public void onRailStart() {}
    @Override public void onOrbCollected(int index) {}
    @Override public void onShieldSave(int cause) {}
    @Override public void onGapCleared() {}
    @Override public void onCrash(int cause) {}
    @Override public void onTumble(float impact) {}
}
