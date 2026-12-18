package controller.attack;

import javafx.animation.Transition;
import javafx.application.Platform;
import javafx.scene.paint.Color;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.render.map.Map;
import javafx.scene.layout.AnchorPane;

public abstract class RangedUnitAttack extends UnitAttack {
    private boolean insideRadius;
    private double widthLowe;
    private double[] nearestPointLineTo;

    protected RangedUnitAttack(MobileEntity unit, AnchorPane root, Map map) {
        super(unit, root, map);
        this.nearestPointLineTo = new double[2];
    }

    private double centerX() {
        return unit.getImageView().getX() + (unit.getImageView().getFitWidth() / 2);
    }

    private double centerY() {
        return unit.getImageView().getY() + (unit.getImageView().getFitHeight() / 2);
    }

    @Override
    protected EntityBuilding moveToward() {
        widthLowe = Double.MAX_VALUE;
        EntityBuilding building = null;
        for (Entity node : map.getBuildingsMap()) {
            if (node instanceof EntityBuilding entityBuilding) {
                double width = distance(centerX(), centerY(),
                        entityBuilding.getImageView().getX() + (entityBuilding.getImageView().getFitWidth() / 2),
                        entityBuilding.getImageView().getY() + (entityBuilding.getImageView().getFitHeight() / 2));
                if (width < widthLowe) {
                    widthLowe = width;
                    building = entityBuilding;
                    insideRadius = true;
                }
            }
        }
        if (attackRange() < widthLowe && building != null) {
            for (Entity node : map.getBuildingsMap()) {
                if (node instanceof EntityBuilding entityBuilding) {
                    double[] nearestPoint = nearestPointOnCircle(
                            entityBuilding.getImageView().getX() + (entityBuilding.getImageView().getFitWidth() / 2),
                            entityBuilding.getImageView().getY() + (entityBuilding.getImageView().getFitHeight() / 2),
                            attackRange(), centerX(), centerY());
                    double width = distance(centerX(), centerY(), nearestPoint[0], nearestPoint[1]);
                    if (width < widthLowe) {
                        widthLowe = width;
                        building = entityBuilding;
                        nearestPointLineTo = nearestPoint;
                        insideRadius = false;
                    }
                }
            }
            MoveTo moveTo = new MoveTo(unit.getImageView().getX(), unit.getImageView().getY());
            LineTo lineTo = new LineTo(nearestPointLineTo[0], nearestPointLineTo[1]);
            Path path = new Path();
            path.getElements().addAll(moveTo, lineTo);
            double travelMs = UnitMotion.travelMillis(unit, path);
            Transition transition = UnitMotion.walk(unit, path, travelMs);
            runOnFx(transition::play);
            long start = System.currentTimeMillis();
            long elapsed = 0;
            while (elapsed < (long) travelMs) {
                if (unit.getHp() <= 0) {
                    unit.setDead();
                    break;
                }
                await(300);
                elapsed = System.currentTimeMillis() - start;
            }
        } else if (building == null) {
            unit.setDead();
        }
        return building;
    }

    /** Fires a homing shot from the shooter at the building; the hit lands when it arrives. */
    private void shoot(cr0s.javara.entity.MobileEntity shooter, EntityBuilding building, Color color) {
        Platform.runLater(() -> {
            javafx.geometry.Point2D target = AttackEffects.center(building.getImageView());
            UnitMotion.face(shooter, target.getX(), target.getY());
            javafx.geometry.Point2D hand = UnitMotion.hand(shooter);
            AttackEffects.projectile(root, hand.getX(), hand.getY(),
                () -> AttackEffects.center(building.getImageView()), color, 600,
                () -> {
                    javafx.geometry.Point2D hit = AttackEffects.center(building.getImageView());
                    AttackEffects.flashImpact(root, hit.getX(), hit.getY(), color);
                    AttackEffects.pulse(building.getImageView());
                });
        });
    }

    @Override
    protected void attack(EntityBuilding building) {
        while (building.getHp() >= 0) {
            if (unit.getHp() <= 0) {
                unit.setDead();
                break;
            }
            shoot(unit, building, Color.web("#00BFFF"));
            building.setHp(building.getHp() - unit.getDamagePerSecond());
            await(1000);
        }
        if (!unit.isDead()) {
            map.getBuildingsMap().remove(building);
            runOnFx(() -> {
                AttackEffects.destroyBuilding(root, building.getImageView());
                myNotify();
            });
            await();
        }
    }
}
