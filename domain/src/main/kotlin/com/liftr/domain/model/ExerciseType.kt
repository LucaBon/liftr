package com.liftr.domain.model

enum class ExerciseType {
    FRONT_SQUAT,
    BACK_SQUAT,
    AIR_SQUAT,
    BENCH_PRESS,
    DEADLIFT,
    CLEAN,
    SNATCH,
    VERTICAL_JUMP,
    LOADED_JUMP,
    APPROACH_JUMP;

    fun isJumpExercise(): Boolean = this == VERTICAL_JUMP || this == LOADED_JUMP || this == APPROACH_JUMP

    /**
     * Exercises timed from very fast movement (jump flight, the pull of a
     * clean or snatch), which benefit from the highest recording frame rate.
     */
    fun isFastMovement(): Boolean = isJumpExercise() || this == CLEAN || this == SNATCH

    /** False for bodyweight exercises, which are performed without a weight. */
    fun hasExternalLoad(): Boolean = this != VERTICAL_JUMP && this != APPROACH_JUMP && this != AIR_SQUAT

    /**
     * False for the air squat: its "bar path" would be the sideways sway of
     * the shoulders, which move forward and back in a normal bodyweight
     * squat, so it says nothing about the rep.
     */
    fun hasBarPath(): Boolean = this != AIR_SQUAT

    /**
     * Whether a straight path is part of the rep score. An approach jump has a
     * path worth showing, but it travels forward with the run-up by design.
     */
    fun scoresBarPath(): Boolean = hasBarPath() && this != APPROACH_JUMP

    /**
     * Whether the rep score has a depth part: a squat's depth, or a deadlift's
     * lockout, which takes its place. No other lift measures one.
     */
    fun scoresDepth(): Boolean = isSquat() || this == DEADLIFT

    /**
     * The phases whose duration says how well a rep's tempo was kept. A
     * deadlift is judged on its pull alone: its lowering and floor rest come
     * after the rep. A clean, snatch or jump has none: its first phase is a
     * pull or a dip, not a controlled lowering, and the rest is explosive.
     */
    fun tempoPhases(): kotlin.collections.Set<MovementPhase> = when {
        isSquat() || this == BENCH_PRESS ->
            setOf(MovementPhase.ECCENTRIC, MovementPhase.BOTTOM, MovementPhase.CONCENTRIC)
        this == DEADLIFT -> setOf(MovementPhase.CONCENTRIC)
        else -> emptySet()
    }

    /** Any squat, with a barbell or without one. */
    fun isSquat(): Boolean = this == FRONT_SQUAT || this == BACK_SQUAT || this == AIR_SQUAT

    /**
     * Barbell lifts whose bar is followed by its plate in video: side-on, the
     * plate hides the shoulders (squats) or wrists (bench press, deadlift) the
     * landmarks would track.
     */
    fun tracksBarPlate(): Boolean = this == FRONT_SQUAT || this == BACK_SQUAT || this == BENCH_PRESS || this == DEADLIFT

    /**
     * A rep that starts with the lift (the pull from the floor) rather than
     * with lowering, so it is complete at lockout and its lowering comes after.
     */
    fun startsWithConcentric(): Boolean = this == DEADLIFT

    /** The barbell lifts tracked at the wrists from floor to catch. */
    fun isOlympicLift(): Boolean = this == CLEAN || this == SNATCH

    /**
     * Whether [phase] is part of the lifting (concentric) movement whose mean
     * velocity is the rep's velocity. Squats and the bench lift in CONCENTRIC;
     * a deadlift starts with it; a clean or snatch lifts through the first pull
     * (ECCENTRIC) and second pull (BOTTOM) up to the catch (CONCENTRIC), which
     * is the lifter dropping under the bar.
     */
    fun isConcentricPhase(phase: MovementPhase): Boolean = when (this) {
        FRONT_SQUAT, BACK_SQUAT, AIR_SQUAT, BENCH_PRESS, DEADLIFT,
        VERTICAL_JUMP, LOADED_JUMP, APPROACH_JUMP -> phase == MovementPhase.CONCENTRIC
        CLEAN, SNATCH -> phase == MovementPhase.ECCENTRIC || phase == MovementPhase.BOTTOM
    }

    /**
     * Whether a side-on camera can be told from a front one by the athlete's
     * standing shoulder width. Every exercise is filmed from the side, but a
     * lifter lying on a bench never stands, so its view can't be judged.
     */
    fun canJudgeCameraView(): Boolean = this != BENCH_PRESS

    /**
     * Phases in which the athlete stands upright, where shoulder width shows
     * the camera view. A deadlift, clean or snatch waits bent over the bar, so
     * only its top counts; a jump's top is in flight, so only its rest counts.
     */
    fun isStandingPhase(phase: MovementPhase): Boolean = when {
        isJumpExercise() -> phase == MovementPhase.IDLE
        this == DEADLIFT || this == CLEAN || this == SNATCH -> phase == MovementPhase.TOP
        else -> phase == MovementPhase.IDLE || phase == MovementPhase.TOP
    }

    fun getDisplayName(): String = when (this) {
        FRONT_SQUAT -> "Front Squat"
        BACK_SQUAT -> "Back Squat"
        AIR_SQUAT -> "Air Squat"
        BENCH_PRESS -> "Bench Press"
        DEADLIFT -> "Deadlift"
        CLEAN -> "Clean"
        SNATCH -> "Snatch"
        VERTICAL_JUMP -> "Vertical Jump"
        LOADED_JUMP -> "Loaded Jump"
        APPROACH_JUMP -> "Approach Jump"
    }
}
