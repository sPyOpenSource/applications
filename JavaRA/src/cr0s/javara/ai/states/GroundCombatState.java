package cr0s.javara.ai.states;

import java.util.HashSet;

import cr0s.javara.ai.AIPlayer;
import cr0s.javara.ai.Squad;
import cr0s.javara.ai.StateMachine.IState;
import cr0s.javara.entity.actor.EntityActor;
import cr0s.javara.order.Order;
import cr0s.javara.render.World;
import cr0s.javara.util.Pos;

/**
 * An attacking squad. It first gathers at a rally point on the way to its
 * target, so it arrives as one group instead of a trickle of units. Then it
 * fights: armed enemies close to the squad come first, otherwise it works on
 * its main target. If it makes no progress on a target for a while (blocked
 * path, unreachable spot) it gives that target up and picks another.
 *
 * Squads are ticked every {@code attackForceInterval} (30) game ticks, so the
 * counters below are in squad updates, not game ticks.
 */
public class GroundCombatState extends GroundStateBase implements IState {

    /** How far from the spawn, towards the target, the squad gathers. */
    static final int RALLY_DISTANCE_CELLS = 12;
    /** A member within this many cells of the rally point counts as arrived. */
    static final int RALLY_RADIUS_CELLS = 6;
    /** Share of members that must have arrived before the squad sets off. */
    static final double RALLY_QUORUM = 0.75;
    /** Give up waiting for stragglers after this many updates (~20 s). */
    static final int MAX_STAGING_UPDATES = 40;
    /** Updates without getting closer or doing damage before a target is dropped (~30 s). */
    static final int MAX_NO_PROGRESS_UPDATES = 60;

    private boolean staged;
    private int stagingUpdates;
    private Pos rally;

    private EntityActor trackedTarget;
    private double bestDistance;
    private int trackedHp;
    private int noProgressUpdates;
    private final HashSet<EntityActor> ignored = new HashSet<>();

    @Override
    public void activate(Squad squad) {
        this.staged = false;
        this.stagingUpdates = 0;
        this.rally = null;
        squad.setHoldOrders(true);
    }

    @Override
    public void tick(Squad squad) {
        if (!squad.isValid()) {
            return;
        }

        if (squad.shouldRetreat()) {
            squad.setHoldOrders(false);
            squad.getFsm().changeState(squad, new GroundRetreatState(), true);
            return;
        }

        AIPlayer bot = squad.getBot();

        if (!this.staged) {
            if (!this.stage(squad, bot)) {
                return;
            }
            this.staged = true;
            squad.setHoldOrders(false);
            // Send everyone at the target together.
            squad.orderAttack(false);
        }

        Pos center = squad.getCenter();

        // Deal with armed enemies around the squad before anything else, so
        // it doesn't walk past turrets and tanks shooting at it.
        EntityActor threat = bot.nearestArmedThreat(squad, center, bot.engageRadius);
        EntityActor current = squad.targetIsValid() && squad.getTarget().getTargetEntity() instanceof EntityActor t ? t : null;
        if (threat != null && threat != current
                && (current == null || !AIPlayer.isArmedThreat(current)
                    || current.getPosition().distanceTo(center) > bot.engageRadius * 24.0)) {
            squad.setTarget(threat);
            current = threat;
        }

        if (current == null || this.ignored.contains(current)) {
            current = bot.chooseSquadTarget(squad, this.ignored);
            if (current == null) {
                return;
            }
            squad.setTarget(current);
        }

        this.trackProgress(squad, current, center);

        squad.orderAttack(true);
    }

    /**
     * Gathers the squad at the rally point.
     * @return true once enough members have arrived or waiting took too long
     */
    private boolean stage(Squad squad, AIPlayer bot) {
        if (this.rally == null) {
            this.rally = this.chooseRally(squad, bot);
            if (this.rally == null) {
                return true;
            }
            for (EntityActor u : squad.getUnits()) {
                if (!u.isDead()) {
                    u.resolveOrder(new Order("Move", u, this.rally));
                }
            }
        }

        this.stagingUpdates++;

        int living = 0;
        int arrived = 0;
        double radius = RALLY_RADIUS_CELLS * 24.0;
        for (EntityActor u : squad.getUnits()) {
            if (u.isDead()) {
                continue;
            }
            living++;
            if (u.getPosition().distanceTo(this.rally) <= radius) {
                arrived++;
            } else if (u.isIdle()) {
                // Re-send units that stopped short (blocked, nudged away).
                u.resolveOrder(new Order("Move", u, this.rally));
            }
        }

        return living == 0
                || arrived >= Math.ceil(living * RALLY_QUORUM)
                || this.stagingUpdates >= MAX_STAGING_UPDATES;
    }

    /** A passable cell {@link #RALLY_DISTANCE_CELLS} from the spawn towards the target. */
    private Pos chooseRally(Squad squad, AIPlayer bot) {
        Pos spawn = bot.getPlayerSpawnPoint();
        if (spawn == null) {
            return null;
        }

        EntityActor target = bot.chooseSquadTarget(squad, null);
        if (target == null) {
            return null;
        }
        if (squad.getTarget() == null || !squad.targetIsValid()) {
            squad.setTarget(target);
        }

        Pos to = target.getPosition();
        double dx = to.getX() - spawn.getX();
        double dy = to.getY() - spawn.getY();
        double len = Math.sqrt(dx * dx + dy * dy);
        double step = RALLY_DISTANCE_CELLS * 24.0;
        if (len < step * 1.5) {
            // Target is close to home: no point gathering first.
            return null;
        }

        double rx = spawn.getX() + dx / len * step;
        double ry = spawn.getY() + dy / len * step;
        for (int attempt = 0; attempt < 10; attempt++) {
            // Pos(double, double) is in pixels; Pos(int, int) would be cells.
            Pos candidate = new Pos(rx + World.getRandomInt(-2, 3) * 24.0, ry + World.getRandomInt(-2, 3) * 24.0);
            if (bot.world.isCellPassable(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Drops the target if the squad neither gets closer nor damages it for
     * {@link #MAX_NO_PROGRESS_UPDATES} updates.
     */
    private void trackProgress(Squad squad, EntityActor target, Pos center) {
        if (center == null) {
            return;
        }
        double distance = target.getPosition().distanceTo(center) / 24.0;

        if (target != this.trackedTarget) {
            this.trackedTarget = target;
            this.bestDistance = distance;
            this.trackedHp = target.getHp();
            this.noProgressUpdates = 0;
            return;
        }

        if (distance < this.bestDistance - 1.5 || target.getHp() < this.trackedHp) {
            this.bestDistance = Math.min(this.bestDistance, distance);
            this.trackedHp = target.getHp();
            this.noProgressUpdates = 0;
            return;
        }

        if (++this.noProgressUpdates >= MAX_NO_PROGRESS_UPDATES) {
            this.ignored.add(target);
            this.trackedTarget = null;
            squad.clearTarget();
        }
    }

    @Override
    public void deactivate(Squad squad) {
        squad.setHoldOrders(false);
    }
}
