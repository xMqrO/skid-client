/**
 * SpeedTelly — Speed Telly mod engine, ported to a Raven B4 script.
 *
 * This is the mod's own code, transcribed: the same TurnPath Bézier reference
 * tables, the same 36/38/39 click cadence, the same BridgeCycle state machine,
 * the same OffsetProfile axes and deltas. Nothing here is re-derived, so the
 * movement matches the Forge build rather than approximating it.
 *
 * Stage 1 (this file): core maths — TurnPath, SpeedPitch, TurnKeys, ClickCadence,
 * BridgeCycle, AimRandom, OffsetProfile. The platform adapter and the SprintBridge
 * tick loop follow in the next stages.
 */

// ===========================================================================
// Value types the engine is written against. Raven supplies Vec3 and Block;
// the mod's code is written in terms of integer block positions and facing,
// so those are declared here rather than assumed from the host client.
// ===========================================================================

static class BlockPos {
    final int x, y, z;
    BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    BlockPos offset(int dx, int dy, int dz) { return new BlockPos(x + dx, y + dy, z + dz); }
    BlockPos up() { return offset(0, 1, 0); }
    int getY() { return y; }
    public boolean equals(Object o) {
        if (!(o instanceof BlockPos)) return false;
        BlockPos p = (BlockPos) o;
        return x == p.x && y == p.y && z == p.z;
    }
    public int hashCode() { return x * 31 + y * 7 + z; }
    public String toString() { return x + "," + y + "," + z; }
}

static class Vec3d {
    final double x, y, z;
    Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
    static Vec3d ofCenter(BlockPos p) { return new Vec3d(p.x + .5, p.y + .5, p.z + .5); }
    Vec3d add(Vec3d o) { return new Vec3d(x + o.x, y + o.y, z + o.z); }
    Vec3d add(double dx, double dy, double dz) { return new Vec3d(x + dx, y + dy, z + dz); }
    Vec3d subtract(Vec3d o) { return new Vec3d(x - o.x, y - o.y, z - o.z); }
    Vec3d multiply(double m) { return new Vec3d(x * m, y * m, z * m); }
    double dotProduct(Vec3d o) { return x * o.x + y * o.y + z * o.z; }
    double lengthSquared() { return x * x + y * y + z * z; }
    double length() { return Math.sqrt(lengthSquared()); }
    double squaredDistanceTo(Vec3d o) { return subtract(o).lengthSquared(); }
    Vec3d normalize() { double l = length(); return l == 0 ? this : multiply(1 / l); }
}

static class EnumFacing {
    static final EnumFacing UP = new EnumFacing("UP");
    static final EnumFacing DOWN = new EnumFacing("DOWN");
    static final EnumFacing NORTH = new EnumFacing("NORTH");
    static final EnumFacing SOUTH = new EnumFacing("SOUTH");
    static final EnumFacing EAST = new EnumFacing("EAST");
    static final EnumFacing WEST = new EnumFacing("WEST");
    final String name;
    EnumFacing(String name) { this.name = name; }
    int frontX() { return this == EAST ? 1 : this == WEST ? -1 : 0; }
    int frontY() { return this == UP ? 1 : this == DOWN ? -1 : 0; }
    int frontZ() { return this == SOUTH ? 1 : this == NORTH ? -1 : 0; }
    boolean xAxis() { return this == EAST || this == WEST; }
    boolean zAxis() { return this == SOUTH || this == NORTH; }
}

static class MovingObjectPosition {
    static final int BLOCK = 0, MISS = 1;
    int typeOfHit = MISS;
    BlockPos pos;
    EnumFacing sideHit;
    Vec3d hitVec;
    BlockPos getBlockPos() { return pos; }
}

// ===========================================================================
// OffsetProfile — verbatim, minus file IO (the preset is inline below)
// ===========================================================================

static class Axis {
    final String label;
    final double range;
    Axis(String label, double range) { this.label = label; this.range = range; }

    static final Axis EDGE_TRAVEL = new Axis("Landing target", (570 - 270) / 1000.0);
    static final Axis RELEASE_SPREAD = new Axis("Final turn spread", 9.9);
    static final Axis TURN_YAW = new Axis("Turnout yaw", 0.8);
    static final Axis PLACEMENT_YAW = new Axis("Classic placement yaw", 1.0);
    static final Axis FLAT_ENTRY = new Axis("Flat entry yaw", 0.8);
    static final Axis FLAT_EXIT = new Axis("Flat exit yaw", 0.8);
    static final Axis FORWARD_PITCH = new Axis("Forward pitch", 1.0);
    static final Axis RETURN_PITCH = new Axis("Return pitch", 0.4);
    static final Axis FACE = new Axis("Classic hit height", 0.025);
    static final Axis DIP = new Axis("Final pitch dip", 0.6);
    static final Axis FLAT_FACE = new Axis("Flat hit height", 0.025);
    static final Axis LIFT = new Axis("Opening pre-aim height", 0.09);
    static final Axis BOW = new Axis("Flat stroke curvature", 0.15);
    static final Axis RETURN_BOW = new Axis("Return curvature", 0.06);
    static final Axis LANE = new Axis("Lateral lane target", 0.012);
    static final Axis LANDING = new Axis("Landing inset", 0.006);
    static final Axis PLACE_PEAK = new Axis("Placement turn peak", 0.015);
    static final Axis RETURN_PEAK = new Axis("Return turn peak", 0.015);
    static final Axis EASE = new Axis("Last-block easing", 0.025);
    static final Axis FLAT_RETURN_PEAK = new Axis("Return turn peak", 0.015);
    static final Axis FLAT_RETURN_BOW = new Axis("Return curvature", 0.06);
    static final Axis FLAT_LANE = new Axis("Exit lane", 0.012);
    static final Axis FLAT_TURNOUT = new Axis("Turnout yaw", 0.8);
    static final Axis OPEN_GROUND = new Axis("Opening ground aim", 0.025);
    static final Axis OPEN_CORNER = new Axis("Opening corner radius", 0.15);
    static final Axis SPEED_ENTRY = new Axis("Placement turn timing", 0.015);
    static final Axis POST_FLAT = new Axis("Post-flat turn lead-in", 0.02);
    static final Axis START_YAW = new Axis("Run-up starting yaw", 0.8);
    static final Axis START_PITCH = new Axis("Run-up starting pitch", 1.2);
    static final Axis START_VAR = new Axis("Starting aim spread", 0.65);
    static final Axis OPEN_TIME = new Axis("Opening sight hold", 0.08);
    static final Axis FLAT_VAR = new Axis("Flat turn variation", 0.025);
    static final Axis SPEED_VAR = new Axis("Speed turn variation", 0.06);
    static final Axis SPEED_KEYS = new Axis("Strafe timing", 0.06);
    static final Axis FLAT_KEYS = new Axis("Strafe timing", 0.06);
    static final Axis SPEED_CLICK = new Axis("First contact preference", 2.0);
    static final Axis FLAT_CLICK = new Axis("Use contact phase", 0.012);
    static final Axis SPEED_PITCH_ARC = new Axis("Entry pitch curvature", 0.08);
    static final Axis SPEED_DIP_TIME = new Axis("Entry pitch timing", 0.025);
    static final Axis SPEED_YAW_SPREAD = new Axis("Placement yaw spread", 0.08);
    static final Axis FLAT_YAW_SPREAD = new Axis("Entry yaw spread", 0.15);
    static final Axis OPEN_RATE = new Axis("Run-up look speed", 0.18);
    static final Axis FLAT_RATE = new Axis("Stroke entry speed", 0.15);
    static final Axis FLAT_CREST = new Axis("Chained pre-aim timing", 0.015);
    static final Axis SPEED_RHYTHM = new Axis("Turn speed variation", 0.040);
    static final Axis FLAT_RHYTHM = new Axis("Turn speed variation", 0.040);
    static final Axis GAIN_HEADING = new Axis("4B final yaw", 0.25);
    static final Axis GAIN_HEIGHT = new Axis("4B final contact height", 0.018);

    static final Axis[] ALL = new Axis[] {
        EDGE_TRAVEL, RELEASE_SPREAD, TURN_YAW, PLACEMENT_YAW, FLAT_ENTRY, FLAT_EXIT,
        FORWARD_PITCH, RETURN_PITCH, FACE, DIP, FLAT_FACE, LIFT, BOW, RETURN_BOW, LANE,
        LANDING, PLACE_PEAK, RETURN_PEAK, EASE, FLAT_RETURN_PEAK, FLAT_RETURN_BOW,
        FLAT_LANE, FLAT_TURNOUT, OPEN_GROUND, OPEN_CORNER, SPEED_ENTRY, POST_FLAT,
        START_YAW, START_PITCH, START_VAR, OPEN_TIME, FLAT_VAR, SPEED_VAR, SPEED_KEYS,
        FLAT_KEYS, SPEED_CLICK, FLAT_CLICK, SPEED_PITCH_ARC, SPEED_DIP_TIME,
        SPEED_YAW_SPREAD, FLAT_YAW_SPREAD, OPEN_RATE, FLAT_RATE, FLAT_CREST,
        SPEED_RHYTHM, FLAT_RHYTHM, GAIN_HEADING, GAIN_HEIGHT
    };

    static int indexOf(Axis a) {
        for (int i = 0; i < ALL.length; i++) if (ALL[i] == a) return i;
        return -1;
    }
}

/** Portable preset. Physical units stay here so the scale matches the mod. */
static class OffsetProfile {
    static final int MIN_LANDING = 270;
    // The first slider stop selects the original footprint rule. It is not a coordinate.
    static final int LEGACY_LANDING = MIN_LANDING - 1;
    static final int MAX_LANDING = 570;

    final int[] levels = new int[Axis.ALL.length];
    boolean enabled = true, center = true, fiveFlat = true;
    int turn = 100;

    OffsetProfile() {
        Arrays.fill(levels, 50);
        set(Axis.START_VAR, 1);
        set(Axis.RELEASE_SPREAD, 30);
        set(Axis.EDGE_TRAVEL, MAX_LANDING);
    }

    int level(Axis axis) { return levels[Axis.indexOf(axis)]; }

    void set(Axis axis, int value) {
        levels[Axis.indexOf(axis)] = value;
    }

    boolean usesLegacyLanding() { return enabled && level(Axis.EDGE_TRAVEL) == LEGACY_LANDING; }
    boolean hasLandingTarget() { return enabled && level(Axis.EDGE_TRAVEL) != LEGACY_LANDING; }

    /** Verbatim from the mod, including the EDGE_TRAVEL and START_VAR special cases. */
    double delta(Axis axis) {
        if (!enabled) return 0;
        int value = level(axis);
        if (axis == Axis.EDGE_TRAVEL) return Math.max(0, value - MIN_LANDING) / 1000.0;
        if (axis == Axis.RELEASE_SPREAD) return value / 10.0;
        if (axis == Axis.START_VAR) return axis.range * (value - 1) / 99.0;
        int d = value - 50;
        return axis.range * d / (d < 0 ? 49.0 : 50.0);
    }

    static OffsetProfile stock(boolean center) {
        OffsetProfile p = new OffsetProfile();
        p.center = center;
        return p;
    }
}

// ===========================================================================
// AimRandom — ThreadLocalRandom shim with the same call shape
// ===========================================================================

static class AimRandom {
    private static final AimRandom INSTANCE = new AimRandom();
    private final Random seeded = new Random();
    static AimRandom current() { return INSTANCE; }
    int nextInt(int bound) { return seeded.nextInt(bound); }
    int nextInt(int from, int to) { return from + seeded.nextInt(to - from); }
    boolean nextBoolean() { return seeded.nextBoolean(); }
    double nextDouble() { return seeded.nextDouble(); }
    double nextDouble(double bound) { return nextDouble(0, bound); }
    double nextDouble(double from, double to) {
        return Math.min(Math.nextDown(to), from + seeded.nextDouble() * (to - from));
    }
    void setSeed(long seed) { seeded.setSeed(seed); }
}

// ===========================================================================
// TurnPath — verbatim. Integrated angular speed, 400 samples per tick.
// ===========================================================================

/** Integrated angular speed, indexed in 125-microsecond samples at the normal game tick rate. */
static class TurnPath {
    static final int SAMPLES_PER_TICK = 400;
    private long start;
    private int length;
    private double peakTime = 0.65, entrySpeed, pitchBow;
    private float yaw, pitch, yawDistance, pitchDistance;
    private boolean openingReturn;
    private double pitchCrestTime;
    private float pitchCrest;
    private int openingLead;
    private boolean evenSpeed, sweepSpeed;
    private double rampFraction;
    private double forwardBias;
    // 127 packed steps are still directional; 128 is an ambiguous half-turn.
    static final float MAX_SAMPLED_SWEEP = 178f;
    private double entryYawRate, entryPitchRate, tangentLength;
    // Normalized angular travel at eighths of several visible turns in the reference rush.
    // The camera accelerates later on the way out than on the way back to the bridge.
    private static final double[][] TO_FORWARD = {
        {0,.008,.048,.150,.335,.559,.831,.974,1},
        {0,.016,.059,.173,.351,.573,.805,.935,1},
        {0,.042,.126,.281,.473,.695,.910,.994,1}
    };
    private static final double[][] TO_BLOCKS = {
        {0,.006,.079,.232,.514,.729,.921,.989,1},
        {0,.027,.128,.255,.523,.772,.933,.993,1},
        {0,.040,.149,.389,.617,.823,.960,.998,1}
    };
    private final double[] controls = new double[13];
    private final double[] work = new double[13];
    private boolean sampledStroke, reboundStroke;
    private double jumpFraction, sourceSlope, carriedYawRate, timeBias;
    private double placementCruise, placementRamp;
    private double accelerationSpan, brakingSpan, reversalSpan, sourceAcceleration;

    void begin(long sample, int duration, float fromYaw, float fromPitch, float toYaw, float toPitch) {
        begin(sample, duration, fromYaw, fromPitch, toYaw, toPitch, 0, 0.65, 0);
    }

    void begin(long sample, int duration, float fromYaw, float fromPitch, float toYaw, float toPitch,
               double incomingYawSpeed, double peakTime, double pitchBow) {
        rhythm = 0;
        openingPitchArc = 0;
        openingReturn = false;
        pitchCrestTime = 0;
        openingLead = 0;
        sampledStroke = reboundStroke = evenSpeed = sweepSpeed = false;
        carriedYawRate = 0;
        reversalSpan = 0;
        timeBias = 0;
        placementCruise = 0;
        forwardBias = 0;
        this.peakTime = peakTime;
        this.pitchBow = pitchBow;
        double rate = Math.max(0, incomingYawSpeed * duration / Math.max(1, Math.abs(toYaw - fromYaw)));
        double area = peakTime / 2 + 0.05 + (0.83 - peakTime) * 0.25 + 0.01125;
        entrySpeed = Math.min(0.3, rate * area / Math.max(0.1, 1 - rate * peakTime / 2));
        start = sample;
        length = Math.max(1, duration);
        yaw = fromYaw;
        pitch = fromPitch;
        yawDistance = toYaw - fromYaw;
        pitchDistance = toPitch - fromPitch;
    }

    /** Round the opener's downward stroke into the return while preserving both angular velocities. */
    void beginOpeningReturn(long sample, int duration, float fromYaw, float fromPitch,
                            float toYaw, float toPitch, FlatLine line) {
        beginOpeningReturn(sample, duration, fromYaw, fromPitch, toYaw, toPitch, line, sample);
    }

    void beginOpeningReturn(long sample, int duration, float fromYaw, float fromPitch,
                            float toYaw, float toPitch, FlatLine line, long lastStrokeSample) {
        beginOpeningReturn(sample, duration, fromYaw, fromPitch, toYaw, toPitch, line, lastStrokeSample, 0);
    }

    void beginOpeningReturn(long sample, int duration, float fromYaw, float fromPitch,
                            float toYaw, float toPitch, FlatLine line, long lastStrokeSample, double peak) {
        begin(sample, duration, fromYaw, fromPitch, toYaw, toPitch);
        if (peak > 0) useSweepSpeed(peak);
        openingReturn = true;
        entryYawRate = line.yawSpeed(lastStrokeSample);
        entryPitchRate = line.pitch(lastStrokeSample) - line.pitch(lastStrokeSample - 1);
        tangentLength = length * 0.65;
        if (entryPitchRate > 0) {
            // Leave room to round the corner before Minecraft's straight-down pitch limit.
            tangentLength = Math.min(tangentLength, (90.0 - fromPitch) / entryPitchRate);
        }
        if (length > 2) {
            // Very short sweeps can visibly accelerate within a single sample. Carry the
            // incoming finite difference across that first sample, then ease to the same deadline.
            double progress = openingProgress(start + 1);
            double tail = tangentWeight(start + 1) - 1;
            if (Math.abs(yawDistance * progress + entryYawRate * tail) > 0.001
                    || Math.abs(pitchDistance * progress + entryPitchRate * tail) > 0.001) {
                openingLead = 1;
                tangentLength = Math.max(0, tangentLength - 1);
            }
        }
    }

    private double openingProgress(long sample) {
        double t = Math.max(0, Math.min(1, (sample - start - openingLead) / (double)(length - openingLead)));
        t = strokeTime(t);
        return sweepSpeed ? sweepProgress(t) : t*t*t*(10 + t*(6*t - 15));
    }

    private double tangentWeight(long sample) {
        if (sample <= start) return 0;
        double elapsed = sample - start - openingLead;
        double lead = openingLead == 0 ? 0 : 1 - openingProgress(sample);
        if (elapsed <= 0 || elapsed >= tangentLength) return lead;
        double t = elapsed / tangentLength, left = 1 - t;
        return lead + elapsed * left*left*left * (1 + 3*t);
    }

    float yawAt(long sample) {
        if (!openingReturn) {
            long yawSample = sample;
            if (pitchCrestTime > 0 && sample > start && sample < start + length) {
                // Keep the first steering step. Bring the row into view before
                // pitch drops, then meet the original pose and speed at contact.
                double t = (sample - start) / (double)length;
                double u = Math.max(0, (3*t - 1) / 2);
                double bend = u*(1-u);
                yawSample += Math.round(2.58 * length * bend*bend);
            }
            double progress = progress(yawSample);
            float value = yaw(progress);
            if (carriedYawRate == 0 || sample <= start) return value;
            double elapsed = sample - start;
            if (reversalSpan > 0) {
                // Brake the outgoing sweep once. The inward stroke picks up the
                // resulting heading and arrives at the original block face.
                double u = Math.min(1, elapsed / reversalSpan);
                double offset = carriedYawRate * reversalSpan * (u - u*u*u * (1 - .5*u));
                return value + (float)(offset * (1 - progress));
            }
            double t = Math.min(1, elapsed / (SAMPLES_PER_TICK * .4));
            double left = 1 - t;
            return value + (float)(carriedYawRate * elapsed * left*left*left * (1 + 3*t));
        }
        return yaw(openingProgress(sample)) + (float)(entryYawRate * tangentWeight(sample));
    }

    /** Sight above a repeated opening flat, keeping a continuous pitch velocity through the sight. */
    void passThroughPitch(double fraction, float sight) {
        pitchCrestTime = fraction;
        pitchCrest = sight;
    }

    float pitchAt(long sample) {
        if (pitchCrestTime > 0) {
            double t = Math.max(0, Math.min(1, (sample - start) / (double)length));
            double front = pitchCrest - pitch, back = pitch + pitchDistance - pitchCrest;
            double a = front / pitchCrestTime, b = back / (1 - pitchCrestTime);
            double tangent = a*b > 0 ? 2*a*b / (a+b) : 0;
            if (t <= pitchCrestTime)
                return pitch + (float)smoothSegment(t / pitchCrestTime, front, 0, tangent * pitchCrestTime);
            return pitchCrest + (float)smoothSegment((t - pitchCrestTime) / (1 - pitchCrestTime),
                    back, tangent * (1 - pitchCrestTime), 0);
        }
        if (!openingReturn) return pitch(progress(sample));
        double t = Math.max(0, Math.min(1, (sample - start) / (double)length));
        double arch = 4 * t * (1 - t);
        return pitch(openingProgress(sample)) + (float)(entryPitchRate * tangentWeight(sample) + openingPitchArc * arch * arch);
    }

    private double rhythm;

    void setRhythm(double amount) {
        rhythm = Math.max(-.10, Math.min(.10, amount));
    }

    // Preserve the first two derivatives at contact. Split at the rebound impulse
    // so the heading at the jump is also independent of this timing adjustment.
    private double strokeTime(double t) {
        if (rhythm == 0 || t <= 0 || t >= 1) return t;
        double u = reboundStroke ? (t < .5 ? 2 * t : 2 * t - 1) : t;
        double arc = 4 * u * (1 - u);
        return t + rhythm * arc * arc * arc * (reboundStroke ? .5 : 1);
    }

    private double openingPitchArc;
    void setOpeningPitchArc(double degrees) { openingPitchArc = degrees; }

    void clear() { length = 0; }
    void useEvenSpeed() { useEvenSpeed(0.22); }
    void useEvenSpeed(double rampFraction) {
        sweepSpeed = false;
        this.rampFraction = rampFraction;
        evenSpeed = true;
    }
    /** Integrate a single rise and fall in angular velocity, with the peak at this fraction of the turn. */
    void useSweepSpeed(double peak) {
        peakTime = Math.max(.1, Math.min(.9, peak));
        sweepSpeed = true;
        evenSpeed = false;
    }

    /** Keep a short Center sweep moving at a comparable speed through its middle. */
    void usePlacementStroke(double mix, boolean centered) {
        useReferenceStroke(true, mix);
        if (centered) {
            // A shorter sweep has less distance to cover in the same three ticks.
            // A rounder ramp uses that time at the ends, preserving the contact and the heading.
            double shortfall = Math.max(0, 1 - Math.abs(yawDistance) / 176.0);
            placementRamp += Math.min(.13, shortfall * (1 - placementRamp));
        }
    }

    /** Blend two observed sweeps once, then interpolate monotonically at render time. */
    void useReferenceStroke(boolean toBlocks, double mix) {
        useReferenceStroke(toBlocks, mix, true);
    }

    void useReferenceStroke(boolean toBlocks, double mix, boolean evenEntry) {
        double[][] family = toBlocks ? TO_BLOCKS : TO_FORWARD;
        mix = Math.max(0, Math.min(2, mix));
        // A three-tick turn needs appreciable travel on both outer samples.
        // Keep the sampled sweep's variation and round both ends of the cruise.
        placementCruise = toBlocks ? (evenEntry ? .80 : .68) : 0;
        placementRamp = .075 + .015 * mix;
        int first = Math.min(1, (int)mix);
        for (int i = 0; i < family[first].length; i++) {
            double position = family[first][i] + (mix - first) * (family[first + 1][i] - family[first][i]);
            if (toBlocks && evenEntry) {
                position = .55 * position + .45 * i / (family[first].length - 1);
            }
            controls[i + 2] = position;
        }
        // Repeated endpoints give this single Bézier zero velocity and acceleration
        // at rest. Ordered control points preserve the measured sweep direction.
        controls[0] = controls[1] = 0;
        controls[11] = controls[12] = 1;
        sampledStroke = true;
    }

    void carryYawRate(double degreesPerSample) { carriedYawRate = degreesPerSample; }
    void roundReversal(double rate, double remainingYaw) {
        if (rate * remainingYaw <= 0 || rate * yawDistance >= 0) return;
        carriedYawRate = rate;
        reversalSpan = Math.min(SAMPLES_PER_TICK, 2 * remainingYaw / rate);
    }
    void setTimeBias(double bias) { timeBias = bias; }

    /** Continue an existing turn in the same direction, preserving its starting angular speed. */
    void continueReferenceStroke(double degreesPerSample) {
        continueReferenceStroke(degreesPerSample, 0);
    }

    void continueReferenceStroke(double degreesPerSample, double degreesPerSampleSquared) {
        if (!sampledStroke || yawDistance == 0) return;
        int degree = controls.length - 1;
        double tangent = Math.max(0, Math.min(1, degreesPerSample * length / yawDistance));
        double acceleration = Math.max(0, Math.min(2, degreesPerSampleSquared * length * length / yawDistance));
        controls[1] = tangent / degree;
        double step = controls[1] + acceleration / (degree * (degree - 1));
        controls[2] = controls[1] + step;
        // Preserve the arriving speed until the rising reference curve overtakes it.
        for (int i = 3; i < controls.length; i++) {
            controls[i] = Math.max(controls[i], controls[i-1] + (i <= degree / 2 ? step : 0));
        }
    }
    /** A grounded sprint rebound needs a forward component at the next physics sample. */
    void useReboundStroke(double atJump) {
        useReboundStroke(atJump, 0);
    }

    void useReboundStroke(double atJump, double incomingRate) {
        useReboundStroke(atJump, incomingRate, 1);
    }

    void useReboundStroke(double atJump, double incomingRate, double strokeMix) {
        useReboundStroke(atJump, incomingRate, 0, strokeMix);
    }

    void useReboundStroke(double atJump, double incomingRate, double incomingAcceleration, double strokeMix) {
        useReboundStroke(atJump, incomingRate, incomingAcceleration, strokeMix, false);
    }

    void useReboundStroke(double atJump, double incomingRate, double incomingAcceleration, double strokeMix, boolean flowing) {
        jumpFraction = atJump;
        sourceSlope = Math.min((flowing ? 1 : .5) * atJump, Math.max(0, incomingRate * .5));
        // The impulse is halfway through this path. Convert the derivatives
        // to that half's local time and keep the ramp monotone.
        sourceAcceleration = Math.min(atJump, Math.max(0, incomingAcceleration * .25));
        accelerationSpan = .30 + .065 * strokeMix;
        brakingSpan = .22 - .030 * strokeMix;
        if (flowing) {
            // Carry the last placement's angular velocity into the turn, then
            // brake over a longer part of the approach to the jump heading.
            accelerationSpan *= .55;
            brakingSpan *= 1.35;
        }
        reboundStroke = true;
    }

    // Integral of a smooth velocity ramp, followed by a cruise and a smooth brake.
    // The area fixes the heading at the sprint impulse regardless of the stroke timing.
    private double beforeImpulse(double t, double endSpeed) {
        // Integrate the initial acceleration as well as the incoming speed,
        // then subtract its area so the takeoff heading is still exact.
        double curvatureArea = sourceAcceleration * accelerationSpan * accelerationSpan / 12;
        double peak = (jumpFraction - curvatureArea - .5 * (accelerationSpan * sourceSlope + brakingSpan * endSpeed))
                / (1 - .5 * (accelerationSpan + brakingSpan));
        if (t < accelerationSpan) {
            double u = t / accelerationSpan;
            return sourceSlope * t + (peak - sourceSlope) * accelerationSpan * u*u*u * (1 - .5*u)
                    + curvatureArea * u*u * (6 - 8*u + 3*u*u);
        }
        if (t > 1 - brakingSpan) {
            double u = (1 - t) / brakingSpan;
            return jumpFraction - endSpeed * (1 - t) - (peak - endSpeed) * brakingSpan * u*u*u * (1 - .5*u);
        }
        return peak * t - .5 * accelerationSpan * (peak - sourceSlope) + curvatureArea;
    }

    private static double smoothSegment(double t, double distance, double v0, double v1) {
        double u = 1 - t;
        return distance*t*t*t*(10 + t*(6*t - 15))
                + v0*t*u*u*u*(1+3*t) - v1*u*t*t*t*(1+3*u);
    }

    private double strokePosition(double t) {
        if (t <= 0 || t >= 1) return t;
        System.arraycopy(controls, 0, work, 0, controls.length);
        for (int n = work.length - 1; n > 0; n--)
            for (int i = 0; i < n; i++) work[i] += (work[i+1] - work[i]) * t;
        return work[0];
    }

    private double sweepProgress(double t) {
        if (t <= 0 || t >= 1) return t;
        if (t <= peakTime) return t - peakTime / Math.PI * Math.sin(Math.PI * t / peakTime);
        double tail = 1 - peakTime;
        return t + tail / Math.PI * Math.sin(Math.PI * (t - peakTime) / tail);
    }

    void carryForwardIntoEntry() {
        forwardBias = .85;
    }
    boolean active() { return length != 0; }
    boolean finished(long sample) { return sample >= start + length; }

    /** Limit an already unwrapped signed sweep so a spectator can infer its direction from the endpoints. */
    static float boundedHeading(float from, float to) {
        return from + Math.max(-MAX_SAMPLED_SWEEP, Math.min(MAX_SAMPLED_SWEEP, to - from));
    }
    float yaw(double progress) { return yaw + (float) (yawDistance * progress); }

    /** Round the end of the opening turn into the existing downward stroke. */
    float openingCornerPitch(long sample, float base, double radius, double entryRate) {
        if (radius <= 0 || Math.abs(yawDistance) < 5 * radius || sample < start || sample >= start + length) return base;
        if (entryRate <= 0) return base;
        // Blend by elapsed time. Using the last few degrees of yaw compressed this
        // bend into one frame on a fast turn. The correction starts at rest and
        // arrives at the raised sight with the downward stroke's angular velocity.
        double span = Math.min(Math.min(1.6 * SAMPLES_PER_TICK, .45 * length), 8 * radius / entryRate);
        double remaining = start + length - sample;
        if (remaining >= span) return base;
        double t = 1 - remaining / span;
        return (float)(base - entryRate * remaining * t*t*t);
    }
    float pitch(double progress) { return pitch + (float) (pitchDistance * (progress + pitchBow * progress * (1 - progress))); }

    double progress(long sample) {
        double t = Math.max(0, Math.min(1, (sample - start) / (double) length));
        t = strokeTime(t);
        if (reboundStroke) {
            double tail = 1 - jumpFraction, atImpulse = 2.1 * tail;
            return t <= .5 ? beforeImpulse(2*t, atImpulse)
                    : jumpFraction + smoothSegment(2*t - 1, tail, atImpulse, 0);
        }
        if (sampledStroke) {
            t -= timeBias * t * (1 - t);
            double reference = strokePosition(t);
            return placementCruise == 0 ? reference
                    : reference + placementCruise * (rampedTravel(t, placementRamp) - reference);
        }
        if (sweepSpeed) return sweepProgress(t);
        if (evenSpeed) {
            t -= forwardBias * t * (1 - t);
            return rampedTravel(t, rampFraction);
        }
        // Integral of a piecewise-linear speed envelope. Peak to quarter speed takes 8% of the sweep.
        final double peak = peakTime, brakeEnd = peak + 0.08, finalBrake = 0.91;
        final double rampArea = (1 + entrySpeed) * peak / 2, brakeArea = (brakeEnd - peak) * 0.625;
        final double coastArea = (finalBrake - brakeEnd) * 0.25;
        final double total = rampArea + brakeArea + coastArea + (1 - finalBrake) * 0.125;
        if (t <= peak) return (entrySpeed * t + (1 - entrySpeed) * t * t / (2 * peak)) / total;
        if (t <= brakeEnd) {
            double dt = t - peak;
            return (rampArea + dt - 0.375 * dt * dt / (brakeEnd - peak)) / total;
        }
        if (t <= finalBrake) return (rampArea + brakeArea + 0.25 * (t - brakeEnd)) / total;
        double left = 1 - t;
        return 1 - 0.125 * left * left / ((1 - finalBrake) * total);
    }

    private static double rampedTravel(double t, double ramp) {
        double area = 1 - ramp;
        double edge = Math.min(t, 1 - t);
        if (edge < ramp) {
            double distance = (edge - ramp / Math.PI * Math.sin(Math.PI * edge / ramp)) / (2 * area);
            return t < .5 ? distance : 1 - distance;
        }
        return (t - ramp / 2) / area;
    }
}

// ===========================================================================
// FlatLine — verbatim. Immutable for the whole flat row.
// ===========================================================================

/** Immutable throughout the flat row. A click cannot restart or slow this stroke. */
static class FlatLine {
    private final long start;
    private final int duration;
    private final Arc arc;
    private final float fromPitch, toPitch, bias;
    private final long[] contactTimes;
    private final long[] strokeTimes;
    private final float[] contactPitches;
    private final boolean gentleEntry;

    /** A large-radius circle through the endpoints of the stroke in yaw/pitch space. */
    static class Arc {
        private final double centerYaw, centerPitch, radiusSquared, rootSign;
        private final float startYaw, startPitch;
        private final boolean bendLate;
        Arc(float yaw, float pitch, float endYaw, double bend) {
            this(yaw, pitch, endYaw, bend, false);
        }
        Arc(float yaw, float pitch, float endYaw, double bend, boolean bendLate) {
            startYaw = yaw;
            startPitch = pitch;
            this.bendLate = bendLate;
            double dx=endYaw-yaw, dy=Math.max(8, 86-pitch);
            double chord=Math.hypot(dx,dy);
            double sag=Math.copySign(Math.max(0.08, Math.min(Math.abs(bend), Math.abs(dx)*0.1)), bend);
            double offset=chord*chord/(8*sag)-sag/2;
            centerYaw=yaw+dx/2+dy/chord*offset;
            centerPitch=pitch+dy/2-dx/chord*offset;
            double x=yaw-centerYaw, y=pitch-centerPitch;
            radiusSquared=x*x+y*y;
            rootSign=Math.signum(x);
        }
        float yaw(float pitch) {
            double y=pitch-centerPitch;
            float yaw = (float)(centerYaw+rootSign*Math.sqrt(Math.max(0,radiusSquared-y*y)));
            if (!bendLate) return yaw;
            // The first five-flat face is far behind the eye. Keep the early
            // part of the stroke inside it, then carry the bend into the turnout.
            double t = Math.max(0, Math.min(1, (pitch - startPitch) / Math.max(8, 86 - startPitch)));
            return startYaw + (float)((yaw - startYaw) * t * t * (3 - 2 * t));
        }
    }

    FlatLine(long start, int duration, Arc arc, float fromPitch, float toPitch, float bias) {
        this.start = start;
        this.duration = duration;
        this.arc = arc;
        this.fromPitch = fromPitch;
        this.toPitch = toPitch;
        this.bias = bias;
        contactTimes = null;
        strokeTimes = null;
        contactPitches = null;
        gentleEntry = false;
    }

    FlatLine(Arc arc, long[] times, float[] pitches) {
        this(arc, times, pitches, false);
    }

    FlatLine(Arc arc, long[] times, float[] pitches, boolean gentleEntry) {
        this(arc, times, times, pitches, gentleEntry);
    }

    /** Contacts retain their poll times; the camera interpolates on the ticks when they are delivered. */
    static FlatLine queuedOpening(Arc arc, long[] polls, long[] ticks, float[] pitches) {
        return new FlatLine(arc, polls, ticks, pitches, false);
    }

    private FlatLine(Arc arc, long[] polls, long[] times, float[] pitches, boolean gentleEntry) {
        this.arc = arc;
        this.gentleEntry = gentleEntry;
        contactTimes = polls.clone();
        strokeTimes = polls == times ? contactTimes : times.clone();
        contactPitches = pitches.clone();
        start = times[0];
        duration = (int)(times[times.length - 1] - start);
        fromPitch = pitches[0];
        toPitch = pitches[pitches.length - 1];
        bias = 0;
    }

    float yaw(float pitch) { return arc.yaw(pitch); }

    boolean hasContactSchedule() { return contactTimes != null; }

    long firstContact() { return contactTimes[1]; }

    long lastSample(boolean queued) {
        long end = start + duration;
        return queued && contactTimes != null && strokeTimes == contactTimes
                ? end + Math.floorMod(-end, (long)TurnPath.SAMPLES_PER_TICK) : end;
    }

    /** Join from the live camera to the first scheduled face on its actual delivery tick. */
    Entry entry(long from, float pitch, double rate, long nextPoll, boolean queued) {
        long poll = contactTimes == null ? nextPoll : contactTimes[1];
        long end = queued ? poll + Math.floorMod(-poll, (long)TurnPath.SAMPLES_PER_TICK) : poll;
        if (end <= from) return null;
        float at = pitch(queued && contactTimes != null ? queuedSample(end, poll) : poll);
        long after = queued && contactTimes != null ? queuedSample(end + 4, Long.MAX_VALUE) : poll + 4;
        double span = end - from;
        double rise = at - pitch;
        if (rise <= 0) return null;
        double in = Math.max(0, rate * span);
        double out = Math.max(0, (pitch(after) - at) * span / 4);
        double scale = Math.min(1, 3 * rise / Math.max(1e-9, Math.hypot(in, out)));
        return new Entry(from, end, pitch, at, in * scale, out * scale);
    }

    static class Entry {
        private final long start, end;
        private final float from, to;
        private final double in, out;

        private Entry(long start, long end, float from, float to, double in, double out) {
            this.start = start;
            this.end = end;
            this.from = from;
            this.to = to;
            this.in = in;
            this.out = out;
        }

        long end() { return end; }

        float pitch(long sample) {
            double t = Math.max(0, Math.min(1, (sample - start) / (double)(end - start)));
            double left = 1 - t;
            return (float)(from + (to - from)*t*t*(3 - 2*t) + t*left*(left*in - t*out));
        }
    }

    boolean contactDue(int index, long sample) {
        return contactTimes == null || index >= 0 && index + 1 < contactTimes.length
                && sample >= contactTimes[index + 1];
    }

    /** Map a frame to the original stroke. Queued contacts arrive together at the next tick. */
    long queuedSample(long wallTime, long pressTime) {
        if (strokeTimes != contactTimes) return wallTime;
        long previousWall = start, previousPose = start;
        final int step = TurnPath.SAMPLES_PER_TICK;
        for (int i = 1; i < contactTimes.length; ) {
            long first = contactTimes[i++];
            long boundary = first + Math.floorMod(-first, (long)step);
            long last = first;
            while (i < contactTimes.length && contactTimes[i] <= boundary) last = contactTimes[i++];
            if (wallTime < boundary) {
                long elapsed = Math.max(0, wallTime - previousWall);
                return previousPose + elapsed * (first - previousPose) / (boundary - previousWall);
            }
            if (wallTime == boundary) return Math.max(first, Math.min(last, pressTime));
            previousWall = boundary;
            previousPose = last;
        }
        return previousPose;
    }

    float pitch(long sample) {
        if (contactTimes != null) return openingPitch(sample);
        double t = Math.min(1, Math.max(0, (sample-start) / (double)duration));
        double u = t + bias*t*(1-t);
        // One acceleration and one deceleration across the entire row.
        double progress = u*u*(3-2*u);
        return fromPitch + (float)((toPitch-fromPitch)*progress);
    }

    /** Interpolate along the same arc with a continuous slope through each contact. */
    private float openingPitch(long sample) {
        if (sample <= start) return fromPitch;
        if (sample >= start + duration) return toPitch;
        int i = 0;
        while (sample > strokeTimes[i + 1]) i++;
        double span = strokeTimes[i + 1] - strokeTimes[i];
        double t = (sample - strokeTimes[i]) / span;
        if (gentleEntry && i == 0) {
            // Leave the raised sight with zero velocity and acceleration. Join
            // the first contact with its original position, velocity and curvature.
            double rest = 1 - t;
            t -= t * rest * rest * rest;
        }
        double left = 1 - t;
        return (float)(left * left * (1 + 2*t) * contactPitches[i] + t*t * (3 - 2*t) * contactPitches[i+1]
                + span * t * left * (left * slope(i) - t * slope(i+1)));
    }

    private double slope(int i) {
        if (i == 0) return 0;
        double a = (double)(contactPitches[i] - contactPitches[i-1]) / (strokeTimes[i] - strokeTimes[i-1]);
        if (i == strokeTimes.length - 1) return a;
        double b = (double)(contactPitches[i+1] - contactPitches[i]) / (strokeTimes[i+1] - strokeTimes[i]);
        return a*b <= 0 ? 0 : 2*a*b/(a+b);
    }

    float yawSpeed(long sample) { return yaw(pitch(sample))-yaw(pitch(sample-1)); }
}

// ===========================================================================
// SpeedPitch — verbatim.
// ===========================================================================

/** The vertical arc across a Classic rebound continues through the horizontal reversal. */
static class SpeedPitch {
    private boolean active;
    private long start, end, descent = Long.MAX_VALUE, contact;
    private float lowSight, highSight, placementSight;
    private double remainingDrop, followTime, approachBias;

    void lift(long start, long end, float from, float to) {
        active = true;
        this.start = start;
        this.end = Math.max(start + 1, end);
        lowSight = from;
        highSight = to;
        remainingDrop = 0;
        approachBias = 0;
        descent = Long.MAX_VALUE;
    }

    /** Reach a single sight without overshooting it. Vary the approach once per turn. */
    void approach(long start, long by, float from, float target, double bias) {
        lift(start, by, from, target);
        approachBias = bias;
        descent = contact = end;
        placementSight = target;
    }

    /** Approach the ground sight, then keep lowering gently until the turn begins. */
    void lookTowardGround(long start, long nearGround, float from, float ground, double reserve, double duration) {
        double tail = Math.min(reserve, Math.max(0, ground - from) * .18);
        lift(start, nearGround, from, (float)(ground - tail));
        if (tail == 0) return;
        remainingDrop = tail;
        followTime = Math.max(duration, tail * (end - start) / (2 * (highSight - lowSight)));
    }

    void settle(long at, long by, float pitch) {
        descent = at;
        contact = Math.max(at + 1, by);
        placementSight = pitch;
    }

    boolean active() { return active; }
    void clear() { active = false; }
    boolean finished(long sample) { return descent != Long.MAX_VALUE && sample >= contact; }

    float at(long sample) {
        if (sample >= contact && descent == contact) return placementSight;
        float fraction = smooth(sample, start, end);
        fraction += (float)(approachBias * fraction * (1 - fraction));
        float lifted = lowSight + (highSight - lowSight) * fraction;
        if (remainingDrop > 0) {
            if (sample < end) {
                double t = Math.max(0, (sample - start) / (double)(end - start));
                lifted += (float)(remainingDrop / followTime * (end - start) * t*t*(t-1));
            } else {
                double elapsed = sample - end;
                lifted += (float)(remainingDrop * elapsed / (followTime + elapsed));
            }
        }
        if (sample <= descent) return lifted;
        return lifted + (placementSight - lifted) * smooth(sample, descent, contact);
    }

    private static float smooth(long sample, long from, long to) {
        double t = Math.min(1, Math.max(0, (sample - from) / (double)(to - from)));
        return (float)(t*t*(3 - 2*t));
    }
}

// ===========================================================================
// TurnKeys — verbatim.
// ===========================================================================

/** Overlap adjacent directions as the camera crosses each 45-degree input sector. */
static class TurnKeys {
    private int sector;
    private int direction;
    private long due;
    private int timingOffset;
    void setTimingOffset(int samples) { timingOffset = samples; }

    void begin(long now, boolean toPlacement, double currentAngle) {
        sector = Math.max(0, Math.min(4, (int) Math.round(currentAngle / 45)));
        direction = toPlacement ? 1 : -1;
        schedule(now);
    }

    private void schedule(long now) {
        due = now + timingOffset + AimRandom.current().nextInt(400, 801);
    }

    void update(long now, double angle) {
        while (direction != 0 && sector + direction >= 0 && sector + direction <= 4) {
            double boundary = 45 * (sector + direction * 0.5);
            double beyond = (angle - boundary) * direction;
            // A fast sweep can exhaust a direction's useful angular window before its timer.
            if (beyond < -3 || (now < due && beyond < 3)) break;
            sector += direction;
            schedule(now);
        }
    }

    boolean forward() { return sector <= 1; }
    boolean back() { return sector >= 3; }
    boolean right() { return sector > 0 && sector < 4; }
}

// ===========================================================================
// ClickCadence — verbatim. RATES is what fixes clicks per tick.
// ===========================================================================

/** Planned contacts are shared by the input dispatcher and the flat-stroke predictor. */
static class ClickCadence {
    private static final int[] RATES = {36, 38, 39};
    private final double[] contacts = new double[32];
    private int head;
    private double spacing;

    ClickCadence copy() {
        ClickCadence result = new ClickCadence();
        System.arraycopy(contacts, 0, result.contacts, 0, contacts.length);
        result.head = head;
        result.spacing = spacing;
        return result;
    }

    void start(long sample) { start(sample, 0); }

    void start(long sample, int contactsPerTick) {
        spacing = contactsPerTick == 0 ? 0 : TurnPath.SAMPLES_PER_TICK / (double)contactsPerTick;
        head = 0;
        contacts[0] = sample;
        for (int i = 1; i < contacts.length; i++) contacts[i] = contacts[i-1] + interval();
    }

    private double interval() {
        if (spacing > 0) return spacing;
        return 8000.0 / RATES[AimRandom.current().nextInt(RATES.length)];
    }

    long contact(int index) { return (long) Math.ceil(contacts[(head + index) % contacts.length]); }
    long nextContact() { return contact(0); }

    /** Keep all planned click intervals when moving the opening stroke later. */
    void shift(long samples) {
        for (int i = 0; i < contacts.length; i++) contacts[i] += samples;
    }

    void consume() {
        int tail = (head + contacts.length - 1) % contacts.length;
        contacts[head] = contacts[tail] + interval();
        head = (head + 1) % contacts.length;
    }

    int contactsThrough(long sample) {
        int count = 0;
        while (nextContact() <= sample) { consume(); count++; }
        return count;
    }
}

// ===========================================================================
// BridgeCycle — verbatim. One step per movement tick.
// ===========================================================================

/** One step per movement tick. The platform adapter supplies observations and applies inputs. */
static class BridgeCycle {
    static final int IDLE = 0, RUN_UP = 1, RUN_UP_TAKEOFF = 2, RUN_UP_FLIGHT = 3,
            BRIDGE_TAKEOFF = 4, BRIDGE_FLIGHT = 5, PLACING = 6, LANDING = 7, STOPPED = 8;

    private int stage = IDLE;
    private boolean jump;
    private boolean rebound;

    boolean canFinishOnRelease() {
        return stage == BRIDGE_FLIGHT || stage == PLACING || stage == LANDING
                || (stage == BRIDGE_TAKEOFF && !rebound);
    }

    void reset() {
        stage = IDLE;
        jump = false;
        rebound = false;
    }

    void stop() {
        stage = STOPPED;
        jump = false;
    }

    void tick(boolean grounded, double verticalVelocity, boolean placedBelow,
              boolean standingOnPlacement, boolean belowBridge) {
        jump = false;
        rebound = false;
        switch (stage) {
            case IDLE:
                if (grounded) stage = RUN_UP;
                break;
            case RUN_UP:
                if (grounded) tapFor(RUN_UP_TAKEOFF);
                else stop();
                break;
            case RUN_UP_TAKEOFF:
                if (!grounded && verticalVelocity > 0) stage = RUN_UP_FLIGHT;
                else stop();
                break;
            case RUN_UP_FLIGHT:
                if (grounded) tapFor(BRIDGE_TAKEOFF);
                break;
            case BRIDGE_TAKEOFF:
                if (!grounded && verticalVelocity > 0) stage = BRIDGE_FLIGHT;
                else stop();
                break;
            case BRIDGE_FLIGHT:
                if (grounded || belowBridge) stop();
                break;
            case PLACING:
            case LANDING:
                if (grounded) {
                    if (standingOnPlacement) {
                        tapFor(BRIDGE_TAKEOFF);
                        rebound = true;
                    } else stop();
                } else if (belowBridge) {
                    stop();
                } else if (placedBelow) {
                    foundSupport();
                }
                break;
            default:
                break;
        }
    }

    /** A player already on the launch ledge has completed the runway approach. */
    void approachLedge() {
        if (stage == IDLE) stage = RUN_UP_FLIGHT;
    }

    void beginPlacement() {
        if (stage == BRIDGE_FLIGHT) stage = PLACING;
    }

    /** A use press can create support before this tick's movement is sampled. */
    void foundSupport() {
        if (stage == PLACING) stage = LANDING;
    }

    private void tapFor(int next) {
        jump = true;
        stage = next;
    }

    int stage() { return stage; }
    boolean jump() { return jump; }
    boolean backward() { return stage == PLACING; }
    boolean moving() { return stage != IDLE && stage != STOPPED; }
}

// ===========================================================================
// FlatBridge — verbatim physics helpers. These decide footing and overshoot.
// ===========================================================================

static class FlatBridge {
    private final BridgeAim aim;

    FlatBridge(BridgeAim aim) { this.aim = aim; }

    BlockPos block(int index) {
        return aim.ledge().offset(aim.outward().frontX() * index, 0, aim.outward().frontZ() * index);
    }

    /** Verbatim: vertical travel to a floor. This is the footing forecast. */
    static int ticksToFloor(Vec3d position, double verticalVelocity, int floorY) {
        double y = position.y, v = verticalVelocity;
        for (int tick = 1; tick <= 20; tick++) {
            y += v;
            if (v < 0 && y <= floorY) return tick;
            v = (v - 0.08) * 0.98;
        }
        return 21;
    }

    static double landingCost(double atTouchdown, double beforeTouchdown, double target, double limit) {
        return Math.abs(atTouchdown - target) + 16 * Math.max(0, beforeTouchdown - limit);
    }

    boolean wouldOvershoot(Vec3d position, Vec3d velocity, int ticks, double target, boolean consecutive, int blocks, double width) {
        Vec3d eye = position;
        Vec3d beforeLanding = eye;
        for (int t = ticks; t > 0; t--) {
            if (t == 1) beforeLanding = eye;
            // At the start of the placement turn W gives way to strafe/back.
            // Forecast the shorter sprint window before deciding to release W.
            boolean sprint = Double.isFinite(target) ? t > 7 : t > 4 || t == 1;
            double acceleration = sprint ? .02548 : .0196;
            Vec3d step = velocity.subtract(aim.back().multiply(acceleration));
            eye = eye.add(step);
            velocity = step.multiply(0.91);
        }
        Vec3d front = Vec3d.ofCenter(block(blocks)).add(Legacy.unit(aim.outward()).multiply(0.5));
        // Let the feet approach the edge, keeping a strip of the footprint on the block.
        double safeOverhang = width / 2.0 - .07;
        double powered = eye.subtract(front).dotProduct(Legacy.unit(aim.outward()));
        if (!Double.isFinite(target)) return powered > safeOverhang;
        // Even the highest target requires positive footing before the last horizontal move.
        double margin = .013 - Math.min(.007, Math.max(0, target - .545));
        double overlapLimit = width * .5 - margin;
        if (consecutive) {
            double preceding = beforeLanding.subtract(front).dotProduct(Legacy.unit(aim.outward()));
            // Preserve late acceleration inside the landing tolerance. An unnecessary
            // release here costs speed on the rebound, when there is no time to regain it.
            if (target >= .465 && ticks <= 4 && powered <= target + .018
                    && preceding <= overlapLimit - .008) return false;
            double best = landingCost(powered, preceding, target, overlapLimit);
            boolean releaseNow = false;
            for (int remaining = 2; remaining <= ticks; remaining++) {
                // Compare a coast now to a smaller one later; early release also drops sprint.
                double input = remaining > 7 ? .02548 : .0196;
                double loss = input * (1 - Math.pow(.91, remaining)) / .09;
                double previousLoss = remaining == 1 ? 0 : (loss - input) / .91;
                double cost = landingCost(powered - loss, preceding - previousLoss, target, overlapLimit)
                        + (remaining > 7 ? .025 : .001) + (remaining == 2 ? .014 : 0);
                if (cost < best) {
                    best = cost;
                    releaseNow = remaining == ticks;
                }
            }
            return releaseNow;
        }
        if (beforeLanding.subtract(front).dotProduct(Legacy.unit(aim.outward())) > overlapLimit) return true;
        // Withholding one air input affects every remaining move. Coast only
        // when it brings the expected landing closer to the selected coordinate.
        double coastDistance = .02548 * (1 - Math.pow(.91, ticks)) / (1 - .91);
        return powered - target > .5 * coastDistance;
    }
}

static class Legacy {
    static final double STEP_DEG = 0.017453292F;

    static double wrap(double v) { return ((v % 360.0) + 540.0) % 360.0 - 180.0; }

    static double clamp(double v, double lo, double hi) { return Math.min(hi, Math.max(lo, v)); }
    static float clamp(float v, float lo, float hi) { return Math.min(hi, Math.max(lo, v)); }
    static int clamp(int v, int lo, int hi) { return Math.min(hi, Math.max(lo, v)); }
    static long clamp(long v, long lo, long hi) { return Math.min(hi, Math.max(lo, v)); }

    /** Verbatim: the mod's rotation basis. Yaw is negated into Minecraft's convention. */
    static Vec3d rotation(float pitch, float yaw) {
        float c = (float) Math.cos(-yaw * STEP_DEG - Math.PI);
        float s = (float) Math.sin(-yaw * STEP_DEG - Math.PI);
        float h = (float) -Math.cos(-pitch * STEP_DEG);
        return new Vec3d(s * h, Math.sin(-pitch * STEP_DEG), c * h);
    }

    static Vec3d unit(EnumFacing f) { return new Vec3d(f.frontX(), f.frontY(), f.frontZ()); }
}

/** Verbatim from Legacy: the local (unrotated) collision shape of a block. */
static class BridgeAim {
    final BlockPos ledge;
    final EnumFacing outward;
    final Vec3d back;

    BridgeAim(BlockPos ledge, EnumFacing outward, Vec3d back) {
        this.ledge = ledge;
        this.outward = outward;
        this.back = back;
    }

    BlockPos ledge() { return ledge; }
    EnumFacing outward() { return outward; }
    Vec3d back() { return back; }

    // Three blocks of travel plus half of the last block, measured from the takeoff center.
    static final double CLASSIC_FRONT_EDGE = 3.5;
    static final double[] SIDE_HEIGHTS = {0.55, 0.85, 0.25, 0.96};
    static final double[] TOP_DEPTHS = {0.5, 0.15, 0.85, 0.03, 0.97};

    static class Face {
        final BlockPos anchor;
        final EnumFacing side;
        Face(BlockPos anchor, EnumFacing side) {
            this.anchor = anchor;
            this.side = side;
        }

        BlockPos anchor() { return anchor; }
        EnumFacing side() { return side; }
        BlockPos destination() { return anchor.offset(side.frontX(), side.frontY(), side.frontZ()); }

        boolean matches(MovingObjectPosition hit) {
            return hit != null && hit.typeOfHit == MovingObjectPosition.BLOCK
                    && anchor.equals(hit.getBlockPos()) && hit.sideHit == side;
        }
    }

    Face flatFace(int index) { return new Face(ledge.offset(outward.frontX() * index, 0, outward.frontZ() * index), outward); }

    // Five blocks observed on a normal speed, relative to the takeoff ledge.
    Face speedFace(int index) {
        BlockPos first = ledge.offset(outward.frontX(), outward.frontY(), outward.frontZ());
        switch (index) {
            case 0: return new Face(ledge, outward);
            case 1: return new Face(first, EnumFacing.UP);
            case 2: return new Face(first.up(), outward);
            case 3: return new Face(first.up().offset(outward.frontX(), 0, outward.frontZ()), outward);
            case 4: return new Face(first.up().offset(outward.frontX(), 0, outward.frontZ()), EnumFacing.UP);
            default: throw new IllegalArgumentException("Speed placement index " + index);
        }
    }

    Face fourBlockExtension() { return new Face(speedFace(3).destination(), outward()); }

    /**
     * Verbatim search over the face heights the mod probes. Returns the closest pitch
     * whose ray actually lands on the target face, or NaN if none do.
     */
    float pitch(Vec3d eye, Vec3d heading, Face target, double preferred, float currentPitch) {
        float closest = Float.NaN;
        Vec3d outer = Vec3d.ofCenter(target.anchor()).add(Legacy.unit(outward).multiply(0.5));
        double reach = 4.5;
        boolean top = target.side() == EnumFacing.UP;
        double[] fractions = top ? TOP_DEPTHS : SIDE_HEIGHTS;
        for (int index = -1; index < fractions.length; index++) {
            double fraction = index < 0 ? preferred : fractions[index];
            Vec3d point = top ? outer.subtract(Legacy.unit(outward).multiply(fraction)) : outer;
            double run = outward.frontX() != 0 ? (point.x - eye.x) / heading.x : (point.z - eye.z) / heading.z;
            if (!(run > 0 && run < reach)) continue;
            double rise = target.anchor().getY() + (top ? 1 : fraction) - eye.y;
            Vec3d ray = heading.multiply(run).add(new Vec3d(0, rise, 0));
            if (ray.lengthSquared() > reach * reach) continue;
            MovingObjectPosition hit = raycast(eye, eye.add(ray.normalize().multiply(reach)));
            if (target.matches(hit)) {
                float pitch = (float) Math.toDegrees(Math.atan2(-rise, run));
                if (!Float.isFinite(currentPitch)) return pitch;
                if (!Float.isFinite(closest) || Math.abs(pitch - currentPitch) < Math.abs(closest - currentPitch)) closest = pitch;
            }
        }
        return closest;
    }

    static MovingObjectPosition raycast(Vec3d eye, Vec3d end) { return ray.cast(eye, end); }

    static RayFn ray = null;

    interface RayFn { MovingObjectPosition cast(Vec3d eye, Vec3d end); }
}

// ===========================================================================
// Box — axis-aligned bounds, ported from the mod's wrapper.
// ===========================================================================

static class Box {
    final double minX, minY, minZ, maxX, maxY, maxZ;

    Box(double x1, double y1, double z1, double x2, double y2, double z2) {
        minX = Math.min(x1, x2); minY = Math.min(y1, y2); minZ = Math.min(z1, z2);
        maxX = Math.max(x1, x2); maxY = Math.max(y1, y2); maxZ = Math.max(z1, z2);
    }

    Box(BlockPos p) { this(p.x, p.y, p.z, p.x + 1, p.y + 1, p.z + 1); }

    Box offset(double dx, double dy, double dz) {
        return new Box(minX + dx, minY + dy, minZ + dz, maxX + dx, maxY + dy, maxZ + dz);
    }

    Vec3d center() { return new Vec3d((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2); }

    boolean intersects(Box o) {
        return minX < o.maxX && maxX > o.minX && minY < o.maxY && maxY > o.minY && minZ < o.maxZ && maxZ > o.minZ;
    }
}

// ===========================================================================
// ClassicRebound — verbatim. Plans the rebound in row coordinates.
// ===========================================================================

/** Plan a rebound in row coordinates. Positive sideways is the mirrored turnout direction. */
static class ClassicRebound {
    static class Launch {
        final double yaw;
        final boolean diagonal;
        final boolean firstAirDiagonal;
        final boolean thirdAirBack;
        final boolean secondAirSide;
        Launch(double yaw, boolean diagonal, boolean firstAirDiagonal, boolean thirdAirBack, boolean secondAirSide) {
            this.yaw = yaw;
            this.diagonal = diagonal;
            this.firstAirDiagonal = firstAirDiagonal;
            this.thirdAirBack = thirdAirBack;
            this.secondAirSide = secondAirSide;
        }
        double yaw() { return yaw; }
        boolean diagonal() { return diagonal; }
        boolean firstAirDiagonal() { return firstAirDiagonal; }
        boolean thirdAirBack() { return thirdAirBack; }
        boolean secondAirSide() { return secondAirSide; }
    }

    static boolean needsStraightInput(double projectedSide) {
        // On this side the usual placement diagonal carries the feet away from
        // the next attachment face. S retains the forward component of the jump.
        return projectedSide < -.06;
    }

    static double centerAngle(double side) {
        return Legacy.clamp(Math.toDegrees(Math.atan2(side, 2.1)), -10, 10);
    }

    static Launch choose(double along, double side, double alongSpeed, double sideSpeed,
                         double maxYaw, double tail, double sideTarget, double lead, double preferredYaw, double inset, boolean centered) {
        double bestCost = Double.POSITIVE_INFINITY;
        Launch best = new Launch(0, false, false, false, false);
        // Shortening the sweep is feasible once the runner can sight diagonally
        // across the row. Until then, favor steering toward that side at takeoff.
        double angleWeight = centered ? .001 : .004 + .037 * Legacy.clamp((side - .23) / .18, 0, 1);
        for (int keys = 0; keys < 16; keys++) {
            boolean diagonal = (keys & 1) != 0;
            boolean airDiagonal = (keys & 2) != 0;
            boolean thirdBack = (keys & 4) != 0;
            boolean secondSide = (keys & 8) != 0;
            for (double yaw = maxYaw; yaw >= Math.min(-34, maxYaw - 6); yaw -= 1.5) {
                double cost = score(along, side, alongSpeed, sideSpeed, yaw, tail,
                        diagonal, airDiagonal, thirdBack, secondSide, sideTarget, lead, inset, centered);
                cost += angleWeight * Math.abs(yaw - preferredYaw);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = new Launch(yaw, diagonal, airDiagonal, thirdBack, secondSide);
                }
            }
        }
        return best;
    }

    private static double score(double z, double x, double vz, double vx, double yaw, double tail,
                                boolean diagonal, boolean airDiagonal, boolean thirdBack, boolean secondSide,
                                double sideTarget, double lead, double inset, boolean centered) {
        double takeoffSide = x + 4 * vx;
        // The sprint impulse follows the camera. Ground acceleration follows W or W+D.
        double view = Math.toRadians(yaw);
        double keys = Math.toRadians(yaw + (diagonal ? 45 : 0));
        vz += .2 * Math.cos(view) + .1274 * Math.cos(keys);
        vx += .2 * Math.sin(view) + .1274 * Math.sin(keys);
        z += vz;
        x += vx;
        vz *= .546;
        vx *= .546;
        double oblique = centered ? centerAngle(takeoffSide) : Legacy.clamp(Math.toDegrees(Math.atan2(.425 + takeoffSide, 1.8)) - 1.5, 1, 34);
        oblique = Math.max(oblique, yaw + tail + 2);
        double back = -180 + oblique;
        double rayPenalty = 0;
        double capClearancePenalty = 0;
        boolean sprint = true;
        for (int tick = 1; tick <= 8; tick++) {
            // Estimate the two interior headings of the three-tick placement turn.
            double fraction = tick==1 ? 0 : tick==2 ? .29 : tick==3 ? .70 : 1;
            double heading = yaw + tail + fraction * (back - yaw - tail);
            int sector = (int)Math.round(Math.abs(heading) / 45);
            if (tick == 1 && airDiagonal) sector = Math.max(sector, 1);
            if (tick == 2 && secondSide) sector = 2;
            if (tick == 3 && thirdBack) sector = 4;
            if (tick >= 4) sector = centered || Double.isFinite(inset) && needsStraightInput(takeoffSide) ? 4 : 3;
            if (tick == 8) {
                heading += lead;
                sector = 4;
            }
            if (sector >= 2) sprint = false;
            double movement = Math.toRadians(heading + sector * 45);
            double acceleration = sprint ? .02548 : .0196;
            vz += acceleration * Math.cos(movement);
            vx += acceleration * Math.sin(movement);
            z += vz;
            x += vx;
            vz *= .91;
            vx *= .91;
            if (tick == 3) {
                double raySide = x - (z - .5) * Math.tan(Math.toRadians(oblique));
                rayPenalty = 7 * Math.max(0, Math.abs(raySide) - .40);
            }
            if (tick == 6) {
                // The fourth contact can only add the raised center once the
                // feet clear its front or side, one movement before touchdown.
                double clearance = Math.max(z - 2.5, Math.abs(x) - .5);
                capClearancePenalty = 12 * Math.max(0, .355 - clearance);
            }
        }
        // Carry landing velocity into the score. A short landing followed by a slow
        // launch can miss the raised center even when the current five blocks fit.
        double forwardCost = 2 * Math.abs(z + 4 * (vz - .25) - 3.60);
        if (Double.isFinite(inset) && (centered || takeoffSide >= .14 || inset < -.36)) {
            // The final one or two air inputs can trim an overshoot. A short launch
            // cannot add those same centimeters back once the fifth block is down.
            double shortfall = BridgeAim.CLASSIC_FRONT_EDGE - inset - z;
            forwardCost = 20 * Math.max(0, shortfall - .012) + 20 * Math.max(0, -shortfall - .032)
                    + 2 * Math.abs(shortfall);
        }
        double lateralError = x + 1.4 * vx - sideTarget;
        if (Double.isFinite(inset) && inset < -.30 && !centered) {
            // Build the side lane before extending the landing. A fast jump straight
            // out of the lane makes the first placement face unreachable.
            forwardCost += Math.min(1, (-inset - .30) * 5) * 6 * Math.abs(lateralError);
        }
        return forwardCost + 12 * Math.max(0, .26 - vz) + (centered ? 7 : 2.3) * Math.abs(lateralError) + rayPenalty + capClearancePenalty
                + 6 * Math.max(0, 3.45 - z) + 5 * Math.max(0, z - 3.76 - (Double.isFinite(inset) ? Math.max(0, -.30 - inset) : 0))
                + 3 * Math.max(0, Math.abs(x) - .58) + .0015 * (yaw + 24);
    }

    private ClassicRebound() {}
}

// ===========================================================================
// TellEngine — the segment driver lifted from SprintBridge's Classic path.
// ===========================================================================

/**
 * Drives one row: the opening turn onto the placement axis, the five contacts,
 * the rebound plan and the turnout. Every angle comes from TurnPath and every
 * click time from ClickCadence, so the motion is the mod's own.
 */
static class TellEngine {
    static final int STEP = TurnPath.SAMPLES_PER_TICK;
    static final int ENTRY_TICKS = 3;
    static final int FIRST_CONTACT_TICKS = 4;
    static final double FOUR_BLOCK_THRESHOLD = .30;
    static final double MIN_FOOT_OVERLAP = .018;
    static final double FOOT_OVERLAP_VARIATION = .03;

    // --- observation, filled by the adapter each tick ---------------------
    Vec3d eye, feet, velocity, body;
    float yaw, pitch;
    boolean onGround;
    double width = .6;

    // --- segment state ----------------------------------------------------
    final OffsetProfile offsets;
    final BridgeCycle CYCLE = new BridgeCycle();
    final TurnPath sweep = new TurnPath();
    final SpeedPitch pitchArc = new SpeedPitch();
    final TurnKeys turnKeys = new TurnKeys();
    final ClickCadence clicks = new ClickCadence();
    final Random random = new Random();

    BridgeAim bridgeAim;
    FlatBridge flat;
    BlockPos takeoff;
    boolean placeRight;
    boolean ordinarySpeed;

    int returnSign = 1;
    float forwardYaw, placementYaw, speedYaw, forwardPitch, classicPitch;
    double strokeLean, leanFrom, leanTo;
    int leanStep, leanLength = 3;
    double placementPeak, returnPeak, returnPitchBow, speedStrokeMix = Double.NaN;
    float[] faceHeights = new float[5];

    int blocksPlaced;
    int tickSample;
    boolean started;
    boolean returning;

    TellEngine(OffsetProfile offsets, boolean placeRight) {
        this.offsets = offsets;
        this.placeRight = placeRight;
    }

    double offset(Axis axis) { return offsets.delta(axis); }

    /** Verbatim helper from SprintBridge: shortest signed difference. */
    static float near(float from, float to) {
        return from + (float) Legacy.wrap(to - from);
    }

    static float directedYaw(float from, float to, int direction) {
        float end = near(from, to);
        return direction * (end - from) < -90 ? end + direction * 360 : end;
    }

    /** Two-argument form used for a plain nearest-heading lookup. */
    static float directedYaw(float from, float to) {
        return near(from, to);
    }

    /**
     * Verbatim from startSegment: anchor the row to the launch line and draw the
     * per-row variation. `opener` is always true for a fresh row.
     */
    void startSegment() {
        takeoff = new BlockPos(floor(feet.x), floor(feet.y - .001), floor(feet.z));
        forwardYaw = snapYaw(yaw);
        returnSign = placeRight ? -1 : 1;
        placementYaw = forwardYaw - returnSign * 180;
        ordinarySpeed = true;

        int outwardIndex = Math.round(forwardYaw / 90f);
        EnumFacing outward = new EnumFacing[] {
            EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.NORTH, EnumFacing.EAST
        }[Math.floorMod(outwardIndex, 4)];
        Vec3d back = Legacy.rotation(0, placementYaw);
        bridgeAim = new BridgeAim(takeoff, outward, back);
        flat = new FlatBridge(bridgeAim);

        // strokeLean walks between two bounds over successive rows.
        strokeLean = random.nextDouble() * .14 + .38;
        if (leanStep == leanLength) {
            leanFrom = strokeLean;
            leanTo = leanTo < .5 ? random.nextDouble() * .2 + .76 : random.nextDouble() * .21 + .08;
            leanLength = random.nextInt(2) + 3;
            leanStep = 0;
        }
        double phase = ++leanStep / (double) leanLength;
        strokeLean = leanFrom + (leanTo - leanFrom) * phase * phase * (3 - 2 * phase);

        speedYaw = placementYaw + (float) Legacy.clamp(returnSign * (random.nextDouble() * 7 - 3.5), -9.8, 9.8);
        forwardPitch = (float) (random.nextDouble() * 14 + 20);
        placementPeak = random.nextDouble() * .10 + .59;
        returnPeak = random.nextDouble() * .14 + .56;
        returnPitchBow = random.nextDouble() * .27 - .42;
        returnPitchBow += offset(Axis.RETURN_BOW);
        for (int i = 0; i < faceHeights.length; i++) {
            faceHeights[i] = (float) (random.nextDouble() * .70 + .16);
            faceHeights[i] += (float) offset(Axis.FLAT_FACE);
        }
        if (Double.isNaN(speedStrokeMix)) speedStrokeMix = random.nextDouble() * 2;

        // The opening stroke: turn from the current heading onto the placement axis.
        int entryTicks = ENTRY_TICKS;
        speedEntry(entryTicks);

        clicks.start(tickSample);
        blocksPlaced = 0;
        started = true;
        returning = false;
        CYCLE.reset();
        CYCLE.approachLedge();
        CYCLE.tick(true, velocity.y, false, false, false);
    }

    /** Verbatim shape of scheduleSpeedEntry/beginSpeedEntry for a grounded launch. */
    void speedEntry(int entryTicks) {
        long contact = tickSample + (long) FIRST_CONTACT_TICKS * STEP;
        int duration = entryTicks * STEP;
        long start = contact - duration;
        int leadIn = (int) Math.round(STEP * (.28 + .04 * random.nextDouble() + offset(Axis.POST_FLAT)));
        float initialYaw = yaw;
        float end = directedYaw(initialYaw, speedYaw, -returnSign);
        sweep.begin(Math.max(start, start + leadIn), duration - leadIn, initialYaw, pitch, end, pitch);
        // A three-tick turn needs appreciable travel on both outer samples.
        sweep.usePlacementStroke(speedStrokeMix, false);
        sweep.continueReferenceStroke(0, 0);
        sweep.setRhythm(offset(Axis.SPEED_RHYTHM) * (2 * strokeLean - 1));
        sweep.setTimeBias(offset(Axis.SPEED_ENTRY) + (.11 + offset(Axis.SPEED_VAR)) * (speedStrokeMix - 1));
        pitchArc.approach(start, contact, pitch, forwardPitch, random.nextDouble() * .32 - .16);
    }

    /** The face this contact should place on, mirroring BridgeAim.speedFace. */
    BridgeAim.Face contactFace(int index) { return bridgeAim.speedFace(index); }

    /**
     * Roll into the next row. The mod re-runs startSegment with the fifth block as
     * the new takeoff, which keeps the anchor on the line the player is already
     * travelling along instead of re-snapping to wherever the camera happens to be.
     */
    void nextSegment() {
        BlockPos fifth = bridgeAim.speedFace(4).destination();
        takeoff = fifth;
        // The row keeps its axis. Only the anchor and the drawn variation change.
        EnumFacing outward = bridgeAim.outward();
        Vec3d back = Legacy.rotation(0, placementYaw);
        bridgeAim = new BridgeAim(takeoff, outward, back);
        flat = new FlatBridge(bridgeAim);

        if (leanStep == leanLength) {
            leanFrom = strokeLean;
            leanTo = leanTo < .5 ? random.nextDouble() * .2 + .76 : random.nextDouble() * .21 + .08;
            leanLength = random.nextInt(2) + 3;
            leanStep = 0;
        }
        double phase = ++leanStep / (double) leanLength;
        strokeLean = leanFrom + (leanTo - leanFrom) * phase * phase * (3 - 2 * phase);

        speedYaw = placementYaw + (float) Legacy.clamp(returnSign * (random.nextDouble() * 7 - 3.5), -9.8, 9.8);
        forwardPitch = (float) (random.nextDouble() * 14 + 20);
        placementPeak = random.nextDouble() * .10 + .59;
        returnPeak = random.nextDouble() * .14 + .56;
        returnPitchBow = random.nextDouble() * .27 - .42;
        returnPitchBow += offset(Axis.RETURN_BOW);
        for (int i = 0; i < faceHeights.length; i++) {
            faceHeights[i] = (float) (random.nextDouble() * .70 + .16);
            faceHeights[i] += (float) offset(Axis.FLAT_FACE);
        }
        if (Double.isNaN(speedStrokeMix)) speedStrokeMix = random.nextDouble() * 2;

        blocksPlaced = 0;
        returning = false;
        CYCLE.reset();
        CYCLE.approachLedge();
        speedEntry(ENTRY_TICKS);
        clicks.start(tickSample);
    }

    /** Turn out along the rebound heading once the fifth block is down. */
    void turnForward() {
        if (returning) return;
        Vec3d right = Legacy.rotation(0, forwardYaw + 90);
        double lanePosition = feet.subtract(Vec3d.ofCenter(takeoff)).dotProduct(right)
                + 4 * velocity.dotProduct(right);

        float current = yaw;
        float travel = Math.min(returnSign * (directedYaw(forwardYaw, returnSign) - current), 189.9f);
        float end = current + returnSign * travel;

        double laneRoom = Legacy.clamp((lanePosition - .20) / .23, 0, 1);
        double tail = AimRandom.current().nextDouble(3.2 + 1.2 * laneRoom, 4.6 + 2.9 * laneRoom);
        double placementHeading = returnSign * (near(current, speedYaw) - forwardYaw);
        double maxYaw = Math.min(14, placementHeading + TurnPath.MAX_SAMPLED_SWEEP - tail);

        ClassicRebound.Launch launch = ClassicRebound.choose(
                feet.subtract(Vec3d.ofCenter(takeoff)).dotProduct(Legacy.unit(bridgeAim.outward())),
                lanePosition, velocity.dotProduct(Legacy.unit(bridgeAim.outward())),
                velocity.dotProduct(right), maxYaw, tail,
                .49 + .025 * (strokeLean - .5) + offset(Axis.LANE),
                7 + .08 * 100,
                placementHeading + 135 + offset(Axis.TURN_YAW) - tail,
                Double.NaN, false);

        end = forwardYaw + returnSign * (float) (launch.yaw() + tail);
        end = TurnPath.boundedHeading(current, end);
        float lead = (float) (AimRandom.current().nextDouble(3.5, 5.5) + offset(Axis.TURN_YAW));
        end = TurnPath.boundedHeading(current, end + returnSign * lead);

        int movesToSupport = onGround ? 1
                : FlatBridge.ticksToFloor(feet, velocity.y, takeoff.y + 2);
        long deadline = tickSample + (long) (movesToSupport + 1) * STEP;
        int duration = (int) Math.max(1, Math.min(2 * STEP, deadline - tickSample));

        float endPitch = yaw == 0 ? pitch : pitch - (float) (AimRandom.current().nextDouble() * 2 + .6);
        endPitch += (float) offset(Axis.RETURN_PITCH);

        cleanSweep();
        sweep.begin(tickSample, duration, yaw, pitch, end, endPitch, .006, returnPeak, returnPitchBow);
        sweep.useReferenceStroke(false, Math.max(0, Math.min(2, AimRandom.current().nextDouble() * 2 + offset(Axis.RETURN_PEAK) * 8)));
        sweep.continueReferenceStroke(lastBlockYawRate(), 0);
        sweep.setRhythm(offset(Axis.SPEED_RHYTHM) * (1 - 2 * strokeLean));

        turnKeys.setTimingOffset((int) Math.round(STEP * offset(Axis.SPEED_KEYS)));
        turnKeys.begin(tickSample, false, 0);
        returning = true;
    }

    /** The sweep's own entry rate, or zero when nothing is live. */
    double lastBlockYawRate() {
        if (!sweep.active()) return 0;
        return sweep.yawAt(tickSample) - sweep.yawAt(tickSample - 1);
    }

    void cleanSweep() {
        sweep.clear();
    }

    static int floor(double v) { return (int) Math.floor(v); }

    static float snapYaw(float v) {
        float wrapped = ((v % 360f) + 360f) % 360f;
        return (Math.round(wrapped / 90f) * 90f) % 360f;
    }
}

// ===========================================================================
// Script entry points. Everything above is the mod's engine; this is the
// adapter that feeds it observations and applies what it decides.
// ===========================================================================

OffsetProfile offsets = OffsetProfile.stock(true);
TellEngine engine = null;

boolean placing;
Vec3 hitPos, hitVec;
String hitSide = "";

// The mod's own preset, so a fresh install behaves exactly like the .telly.
void loadPreset() {
    offsets = OffsetProfile.stock(true);
    offsets.set(Axis.EDGE_TRAVEL, 480);
    offsets.set(Axis.RELEASE_SPREAD, 20);
    offsets.set(Axis.SPEED_ENTRY, 50);
    offsets.set(Axis.SPEED_CLICK, 50);
    offsets.set(Axis.SPEED_KEYS, 50);
    offsets.set(Axis.SPEED_VAR, 50);
    offsets.set(Axis.SPEED_RHYTHM, 50);
    offsets.set(Axis.START_VAR, 1);
}

String[] SLIDERS = new String[] {
    "EDGE_TRAVEL", "RELEASE_SPREAD", "SPEED_ENTRY", "SPEED_CLICK", "SPEED_KEYS",
    "SPEED_VAR", "SPEED_RHYTHM", "SPEED_DIP_TIME", "SPEED_PITCH_ARC", "SPEED_YAW_SPREAD"
};

void onLoad() {
    loadPreset();
    modules.registerSlider("EDGE_TRAVEL", "", 480, 269, 570, 1);
    modules.registerSlider("RELEASE_SPREAD", "deg", 20, 0, 99, 1);
    modules.registerSlider("SPEED_ENTRY", "", 50, 1, 100, 1);
    modules.registerSlider("SPEED_CLICK", "", 50, 1, 100, 1);
    modules.registerSlider("SPEED_KEYS", "", 50, 1, 100, 1);
    modules.registerSlider("SPEED_VAR", "", 50, 1, 100, 1);
    modules.registerSlider("SPEED_RHYTHM", "", 50, 1, 100, 1);
    modules.registerSlider("START_VAR", "", 1, 1, 100, 1);
    modules.registerButton("Show HUD", true);
    modules.registerKey("Trigger", 0);
    modules.registerDescription("Speed Telly engine port. Hold Trigger on a ledge.");
}

void onEnable() {
    readAxes();
    stopEngine();
}

void onDisable() {
    stopEngine();
}

void readAxes() {
    offsets.set(Axis.EDGE_TRAVEL, (int) modules.getSlider(scriptName, "EDGE_TRAVEL"));
    offsets.set(Axis.RELEASE_SPREAD, (int) modules.getSlider(scriptName, "RELEASE_SPREAD"));
    offsets.set(Axis.SPEED_ENTRY, (int) modules.getSlider(scriptName, "SPEED_ENTRY"));
    offsets.set(Axis.SPEED_CLICK, (int) modules.getSlider(scriptName, "SPEED_CLICK"));
    offsets.set(Axis.SPEED_KEYS, (int) modules.getSlider(scriptName, "SPEED_KEYS"));
    offsets.set(Axis.SPEED_VAR, (int) modules.getSlider(scriptName, "SPEED_VAR"));
    offsets.set(Axis.SPEED_RHYTHM, (int) modules.getSlider(scriptName, "SPEED_RHYTHM"));
    offsets.set(Axis.START_VAR, (int) modules.getSlider(scriptName, "START_VAR"));
}

boolean held() {
    return modules.getKeyPressed(scriptName, "Trigger");
}

void stopEngine() {
    placing = false;
    hitPos = null;
    hitVec = null;
    hitSide = "";
    engine = null;
    client.setForward(0);
    client.setJump(false);
    client.setStrafe(0);
}

Vec3d toVec(Vec3 v) { return new Vec3d(v.x, v.y, v.z); }

/** Feed the engine this tick's observation, then let it decide the next step. */
void observe(TellEngine e) {
    Entity me = client.getPlayer();
    Vec3 pos = me.getPosition();
    Vec3 motion = client.getMotion();
    e.feet = toVec(pos);
    e.velocity = motion == null ? new Vec3d(0, 0, 0) : toVec(motion);
    e.eye = new Vec3d(pos.x, pos.y + me.getEyeHeight(), pos.z);
    e.yaw = me.getYaw();
    e.pitch = me.getPitch();
    e.onGround = me.onGround();
    e.tickSample += TellEngine.STEP;
}

void onPreUpdate() {
    Entity me = client.getPlayer();
    if (me == null || !client.getScreen().isEmpty() || !held() || !me.onGround() && engine == null) {
        if (engine != null) stopEngine();
        return;
    }
    readAxes();

    if (engine == null) {
        if (!me.onGround()) return;
        engine = new TellEngine(offsets, true);
        observe(engine);
        engine.startSegment();
        return;
    }

    observe(engine);
    engine.CYCLE.tick(engine.onGround, engine.velocity.y, engine.blocksPlaced > 0, false, false);
    if (engine.CYCLE.stage() == BridgeCycle.STOPPED && engine.onGround && engine.blocksPlaced == 0) {
        stopEngine();
        return;
    }
    client.setForward(1f);
    client.setSprinting(true);
    client.setJump(engine.CYCLE.jump());

    if (placing) flushPlacement();
}

void flushPlacement() {
    placing = false;
    if (hitPos == null) return;
    if (client.placeBlock(hitPos, hitSide, hitVec)) {
        client.swing();
        if (engine != null) {
            engine.blocksPlaced++;
            if (engine.blocksPlaced >= 5) {
                engine.turnForward();
                engine.nextSegment();
            }
        }
    }
    hitPos = null;
    hitVec = null;
    hitSide = "";
}

Float[] getRotations() {
    Entity me = client.getPlayer();
    if (me == null) return null;

    float yaw;
    float pitch;
    if (engine != null && engine.started) {
        yaw = engine.sweep.active() ? engine.sweep.yawAt(engine.tickSample) : me.getYaw();
        pitch = engine.pitchArc.active() ? engine.pitchArc.at(engine.tickSample) : me.getPitch();
    } else {
        // No row yet: sight the face directly below the launch axis.
        BlockPos below = new BlockPos(TellEngine.floor(me.getPosition().x),
                TellEngine.floor(me.getPosition().y - 1.001),
                TellEngine.floor(me.getPosition().z));
        float[] aim = faceAim(below, "UP", .5);
        yaw = aim[0];
        pitch = aim[1];
    }

    if (engine != null && engine.bridgeAim != null && engine.blocksPlaced < 5) {
        queueContact(engine, yaw, pitch);
    }

    client.enableMovementFix();
    return new Float[] { yaw, pitch };
}

/** Confirm the ray reaches the intended face before admitting the click. */
void queueContact(TellEngine e, float yaw, float pitch) {
    if (placing) return;
    BridgeAim.Face face = e.contactFace(Math.min(4, e.blocksPlaced));
    double reach = 4.4;
    Object[] check = client.raycastBlock(reach, yaw, pitch);
    if (check == null) return;
    Vec3 pos = (Vec3) check[0];
    Vec3 off = (Vec3) check[1];
    String side = (String) check[2];
    if (face.anchor().x != TellEngine.floor(pos.x)
            || face.anchor().y != TellEngine.floor(pos.y)
            || face.anchor().z != TellEngine.floor(pos.z)) return;
    if (!face.side().name.equalsIgnoreCase(side)) return;
    hitPos = pos;
    hitSide = side;
    hitVec = off.offset(pos.x, pos.y, pos.z);
    placing = true;
}

/** Yaw and pitch onto the centre of one face of a block. */
float[] faceAim(BlockPos block, String side, double height) {
    Entity me = client.getPlayer();
    double ex = me.getPosition().x;
    double ey = me.getPosition().y + me.getEyeHeight();
    double ez = me.getPosition().z;
    double fx = block.x + 0.5, fy = block.y + height, fz = block.z + 0.5;
    if ("EAST".equals(side)) fx = block.x + 1.0;
    else if ("WEST".equals(side)) fx = block.x;
    else if ("SOUTH".equals(side)) fz = block.z + 1.0;
    else if ("NORTH".equals(side)) fz = block.z;
    double dx = fx - ex, dy = fy - ey, dz = fz - ez;
    double flat = Math.sqrt(dx * dx + dz * dz);
    float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
    float pitch = (float) Math.toDegrees(Math.atan2(-dy, flat));
    return new float[] { yaw, pitch };
}

void onRenderTick(float partialTicks) {
    if (!modules.getButton(scriptName, "Show HUD")) return;
    if (engine == null) return;
    int height = client.getDisplaySize()[1];
    render.text2d("telly " + engine.blocksPlaced + "/5  st" + engine.CYCLE.stage(),
            1, height - 1 - render.getFontHeight(), 1, 0xFFFFFF, true);
}
