// Adapted from TheCyberBrick's Spiders 2.0 for Minecraft 1.7.10, 2026-09-21.
package industries.angelic.nimblespiders.common.entity.movement;

import net.minecraft.entity.EntityCreature;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.util.MathHelper;

import industries.angelic.nimblespiders.common.Vec3d;
import industries.angelic.nimblespiders.common.entity.mob.SpiderClimber;

public class ClimberMoveController extends EntityMoveHelper {

    private final EntityCreature climber;
    private double x, y, z, speed;
    private boolean updating;

    public ClimberMoveController(EntityCreature climber) {
        super(climber);
        this.climber = climber;
    }

    @Override
    public void setMoveTo(double x, double y, double z, double speed) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.speed = speed;
        updating = true;
    }

    @Override
    public boolean isUpdating() {
        return updating;
    }

    @Override
    public double getSpeed() {
        return speed;
    }

    @Override
    public void onUpdateMoveHelper() {
        if (SpiderClimber.get(climber)
            .isPlayerControlled()) {
            updating = false;
            return;
        }
        climber.setMoveForward(0);
        if (!updating) return;
        updating = false;
        SpiderClimber.Orientation orientation = SpiderClimber.get(climber)
            .getOrientation(1);
        Vec3d up = orientation.localY;
        Vec3d offset = new Vec3d(x - climber.posX, y - climber.posY, z - climber.posZ);
        // A destination beyond the rim can lie almost exactly along the
        // attachment normal. Keep steering toward the edge until we round it.
        if (Math.abs(up.y) > .65 && Math.abs(offset.y) < 1 && offset.x * offset.x + offset.z * offset.z > .12)
            offset = new Vec3d(offset.x, 0, offset.z);
        Vec3d direction = offset.subtract(up.scale(offset.dotProduct(up)));
        SpiderClimber.get(climber).debug.move(offset, direction);
        double distance = direction.lengthVector();
        if (distance < .04) return;
        direction = direction.normalize();
        float yaw = 270 - (float) Math
            .toDegrees(Math.atan2(orientation.localZ.dotProduct(direction), orientation.localX.dotProduct(direction)));
        float turn = MathHelper.wrapAngleTo180_float(yaw - climber.rotationYaw);
        climber.rotationYaw += MathHelper.clamp_float(turn, -90, 90);
        // Only accelerate toward the waypoint. At a tight reversal an unscaled
        // forward impulse carries us past the waypoint again on the next tick.
        double alignment = Math.cos(Math.toRadians(Math.max(0, Math.abs(turn) - 90)));
        climber.setAIMoveSpeed(
            (float) (speed * alignment
                * Math.min(1, distance / .32)
                * SpiderClimber.get(climber)
                    .getMovementSpeed()));
    }
}
