package controller.attack;

import javafx.animation.Transition;
import javafx.application.Platform;
import assets.Assets;

import javafx.scene.image.ImageView;
import javafx.scene.layout.AnchorPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.paint.Color;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;

import cr0s.javara.render.map.Map;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.MobileEntity;
import cr0s.javara.entity.building.EntityBuilding;
import cr0s.javara.entity.infantry.EntityGrenadeTrooper;
import cr0s.javara.util.Pos;

public class ArcherBalloonAttack extends Thread {
    private final Assets assets = new Assets();
    
    public ArcherBalloonAttack(double x, double y, AnchorPane root, Map map) {
        this.root = root;
        this.archerBalloon = new EntityGrenadeTrooper(new Pos(x, y));
        this.viewBalloon = new ImageView(archerBalloon.getImages().get(0));
        this.map = map;
        archerBalloon.setImageView(viewBalloon);
        Proportions.fitWidth(viewBalloon, 0.5);
        this.map.getAttackingHeroes().add(archerBalloon);
        this.nearestPointLineTo = new double[2];
    }
    
    private final AnchorPane root;
    private final ImageView viewBalloon;
    private final MobileEntity archerBalloon;
    private final Map map;
    private boolean insideRadius;
    private double widthLowe;
    double[] nearestPointLineTo;
    
    @Override
    public void run() {
        synchronized (this){
            String audioFilePath = assets.get("/assets/audio/balloonDeploy.mp3");
            MediaPlayer mediaPlayer = new MediaPlayer(new Media(audioFilePath));
            mediaPlayer.setAutoPlay(true);
            mediaPlayer.setVolume(0.5);
            Platform.runLater(() -> {
                root.getChildren().add(new MediaView(mediaPlayer));
                root.getChildren().add(viewBalloon);
                AttackEffects.spawn(root, viewBalloon);
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
            while (!archerBalloon.isDead()){
                EntityBuilding building = moveToward();
                if (archerBalloon.isDead())
                    break;
                attack(building);
            }
            String audioFilePathDie = assets.get("/assets/audio/balloonDie.mp3");
            MediaPlayer mediaPlayerDie = new MediaPlayer(new Media(audioFilePathDie));
            mediaPlayerDie.setAutoPlay(true);
            mediaPlayerDie.setVolume(0.5);
            Platform.runLater(() -> {
                AttackEffects.unitDeath(root, viewBalloon);
                root.getChildren().add(new MediaView(mediaPlayerDie));
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
            map.getAttackingHeroes().remove(archerBalloon);
        }
    }
    
    private synchronized EntityBuilding moveToward(){
        widthLowe = 10000;
        double width;
        EntityBuilding building = null;
        for (Entity node : map.getBuildingsMap()){
            if (node instanceof EntityBuilding entityBuilding){
                width = distance(viewBalloon.getX() + (viewBalloon.getFitWidth() / 2), viewBalloon.getY() + (viewBalloon.getFitHeight() / 2),
                        entityBuilding.getImageView().getX() + (entityBuilding.getImageView().getFitWidth() / 2),
                        entityBuilding.getImageView().getY() + (entityBuilding.getImageView().getFitHeight() / 2));
                if(width < widthLowe){
                    widthLowe = width;
                    building = entityBuilding;
                    insideRadius = true;
                }
            }
        }
        if (archerBalloon.getRang() < widthLowe && building != null){
            for (Entity node : map.getBuildingsMap()){
                if (node instanceof EntityBuilding entityBuilding){
                    double[] nearestPoint = nearestPointOnCircle(entityBuilding.getImageView().getX() + (entityBuilding.getImageView().getFitWidth() / 2),
                            entityBuilding.getImageView().getY() + (entityBuilding.getImageView().getFitHeight() / 2),
                            archerBalloon.getRang(), viewBalloon.getX() + (viewBalloon.getFitWidth() / 2),
                            viewBalloon.getY() + (viewBalloon.getFitHeight() / 2));
                    width = distance(viewBalloon.getX() + (viewBalloon.getFitWidth() / 2), viewBalloon.getY() + (viewBalloon.getFitHeight() / 2),
                            nearestPoint[0], nearestPoint[1]);
                    if (width < widthLowe) {
                        widthLowe = width;
                        building = entityBuilding;
                        nearestPointLineTo = nearestPoint;
                        insideRadius = false;
                    }
                }
            }
            MoveTo moveTo = new MoveTo(viewBalloon.getX(), viewBalloon.getY());
            LineTo lineTo = new LineTo(nearestPointLineTo[0], nearestPointLineTo[1]);
            Path path = new Path();
            path.getElements().addAll(moveTo, lineTo);
            double travelMs = UnitMotion.travelMillis(archerBalloon, path);
            Transition transition = UnitMotion.walk(archerBalloon, path, travelMs);
            Platform.runLater(transition::play);
            long startTime = System.currentTimeMillis();
            long elapsedTime = 0;
            while (elapsedTime < (long) travelMs) {
                if (archerBalloon.getHp() <= 0){
                    archerBalloon.setDead();
                    break;
                }
                try {
                    wait(300);
                } catch (InterruptedException e) {
                    e.printStackTrace();
                }
                elapsedTime = System.currentTimeMillis() - startTime;
            }
        }
        else if (building == null){
            archerBalloon.setDead();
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

    private synchronized void attack(EntityBuilding building){
        while (building.getHp() >= 0){
            if (archerBalloon.getHp() <= 0){
                archerBalloon.setDead();
                break;
            }
            shoot(archerBalloon, building, Color.web("#B442F7"));
            building.setHp(building.getHp() - archerBalloon.getDamagePerSecond());
            try {
                wait(1000);
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }
        if (!archerBalloon.isDead()){
            map.getBuildingsMap().remove(building);
            Platform.runLater(() -> {
                AttackEffects.destroyBuilding(root, building.getImageView());
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }
    }

    public synchronized void myNotify(){
        notify();
    }

    public static double distance(double x1, double y1, double x2, double y2) {
        return Math.sqrt(Math.pow(x1 - x2, 2) + Math.pow(y1 - y2, 2));
    }

    public static double[] nearestPointOnCircle(double cx, double cy, double r, double x, double y) {
        double distanceToCenter = distance(x, y, cx, cy);
        if (distanceToCenter < r) {
            return new double[]{x, y};
        } else if (Math.abs(cx - x) < 1e-9) {
            double y1 = cy - r;
            double y2 = cy + r;
            return distance(x, y, cx, y1) < distance(x, y, cx, y2)
                    ? new double[]{cx, y1} : new double[]{cx, y2};
        } else {
            double m1 = (cy - y) / (cx - x);

            double intercept = y - m1 * x;

            double a = 1 + Math.pow(m1, 2);
            double b = -2 * cx + 2 * m1 * (intercept - cy);
            double c = Math.pow(cx, 2) + Math.pow(intercept - cy, 2) - Math.pow(r, 2);

            final double sqrt = Math.sqrt(Math.pow(b, 2) - 4 * a * c);
            double x1 = (-b + sqrt) / (2 * a);
            double x2 = (-b - sqrt) / (2 * a);

            double y1 = m1 * x1 + intercept;
            double y2 = m1 * x2 + intercept;

            double distance1 = distance(x, y, x1, y1);
            double distance2 = distance(x, y, x2, y2);

            if (distance1 < distance2) {
                return new double[]{x1, y1};
            } else {
                return new double[]{x2, y2};
            }
        }
    }
}
