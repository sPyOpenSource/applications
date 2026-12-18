package controller.attack;

import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.ScaleTransition;
import javafx.animation.SequentialTransition;
import javafx.animation.Timeline;
import javafx.animation.Transition;
import javafx.scene.image.Image;
import javafx.application.Platform;
import javafx.util.Duration;

import javafx.scene.image.ImageView;
import javafx.scene.paint.Color;
import javafx.scene.layout.AnchorPane;
import javafx.scene.media.Media;
import javafx.scene.media.MediaPlayer;
import javafx.scene.media.MediaView;
import javafx.scene.shape.LineTo;
import javafx.scene.shape.MoveTo;
import javafx.scene.shape.Path;

import cr0s.javara.render.map.Map;
import cr0s.javara.entity.Entity;
import cr0s.javara.entity.building.EntityBuilding;
import assets.Assets;
import cr0s.javara.entity.aircraft.Dragon;
import cr0s.javara.util.Pos;
import util.Log;

public class DragonAttack extends Thread {
    private final Assets assets = new Assets();
    
    public DragonAttack(double x, double y, AnchorPane root, Map map) {
        this.root = root;
        this.dragon = new Dragon(new Pos(x, y));
        this.viewDragonL = new ImageView(dragon.getImages().get(0));
        this.viewDragonAttackL = new ImageView(dragon.getImages().get(1));
        this.viewDragonR = new ImageView(dragon.getImages().get(2));
        this.viewDragonAttackR = new ImageView(dragon.getImages().get(3));
        this.map = map;
        dragon.setImageView(new ImageView(viewDragonL.getImage()));
        this.map.getAttackingHeroes().add(dragon);
        mediaPlayerAttack.setVolume(0.2);
    }
    
    private final AnchorPane root;
    private final ImageView viewDragonL;
    private final ImageView viewDragonR;
    private final ImageView viewDragonAttackL;
    private final ImageView viewDragonAttackR;
    private final Dragon dragon;
    private final Map map;
    private final String audioFilePathAttack = assets.get("/assets/audio/fire.mp3");
    private final MediaPlayer mediaPlayerAttack = new MediaPlayer(new Media(audioFilePathAttack));

    /** The flying art is 256 px square; the fire art adds this much flame on the side the dragon faces. */
    private static final double ART_SIZE = 256;
    private static final double ART_FLAME = 94;
    /** Middle of the flame in the right-facing fire art, measured from its top-left. */
    private static final double ART_FLAME_MID_X = 269;
    private static final double ART_FLAME_MID_Y = 145;
    /** A slow rise and fall, so the dragon hovers instead of hanging still. */
    private Timeline hover;

    private Timeline hover() {
        if (hover == null) {
            hover = new Timeline(
                    new KeyFrame(Duration.ZERO, new KeyValue(dragon.getImageView().translateYProperty(), 0)),
                    new KeyFrame(Duration.millis(1300),
                            new KeyValue(dragon.getImageView().translateYProperty(), -6, Interpolator.EASE_BOTH)));
            hover.setAutoReverse(true);
            hover.setCycleCount(Animation.INDEFINITE);
        }
        return hover;
    }

    private boolean facesRight(Image image) {
        // the art is named for the side the dragon came from: "L" looks right
        return image == viewDragonL.getImage() || image == viewDragonAttackL.getImage();
    }

    private boolean breathesFire(Image image) {
        return image == viewDragonAttackL.getImage() || image == viewDragonAttackR.getImage();
    }

    /** Left edge of the flame part of the art, which only the left-facing fire art has. */
    private double flameOffset(Image image, double scale) {
        return image == viewDragonAttackR.getImage() ? ART_FLAME * scale : 0;
    }

    /**
     * Switches the dragon's art (FX thread) without the body jumping:
     * the fire art is drawn wider instead of squeezed into the same box,
     * a change of direction plays as a quick turn, and anything else
     * cross-fades.
     */
    private void show(Image next) {
        ImageView view = dragon.getImageView();
        Image prev = view.getImage();
        if (prev == next) {
            return;
        }
        double scale = view.getFitHeight() / ART_SIZE;
        double bodyX = view.getX() + flameOffset(prev, scale);

        ImageView ghost = new ImageView(prev);
        ghost.setX(view.getX());
        ghost.setY(view.getY());
        ghost.setFitWidth(view.getFitWidth());
        ghost.setFitHeight(view.getFitHeight());
        ghost.setTranslateY(view.getTranslateY());
        ghost.setMouseTransparent(true);
        int index = root.getChildren().indexOf(view);
        if (index >= 0) {
            root.getChildren().add(index + 1, ghost);
        }

        view.setImage(next);
        view.setFitWidth((breathesFire(next) ? ART_SIZE + ART_FLAME : ART_SIZE) * scale);
        view.setX(bodyX - flameOffset(next, scale));

        Animation out;
        if (view.getScaleX() != 1 || view.getScaleY() != 1) {
            // still popping in from its spawn: no time to show a turn
            root.getChildren().remove(ghost);
            return;
        } else if (facesRight(prev) != facesRight(next)) {
            // turn: the old view folds away while the new one unfolds
            ScaleTransition fold = new ScaleTransition(Duration.millis(140), ghost);
            fold.setToX(0.05);
            fold.setInterpolator(Interpolator.EASE_IN);
            view.setScaleX(0.05);
            ScaleTransition unfold = new ScaleTransition(Duration.millis(200), view);
            unfold.setToX(1);
            unfold.setInterpolator(Interpolator.EASE_OUT);
            out = new SequentialTransition(fold, unfold);
        } else {
            FadeTransition fade = new FadeTransition(Duration.millis(220), ghost);
            fade.setToValue(0);
            out = fade;
        }
        out.setOnFinished(e -> root.getChildren().remove(ghost));
        out.play();
    }
    
    @Override
    public void run() {
        synchronized (this){
            String audioFilePath = assets.get("/assets/audio/fly.mp3");
            MediaPlayer mediaPlayer = new MediaPlayer(new Media(audioFilePath));
            mediaPlayer.setAutoPlay(true);
            mediaPlayer.setCycleCount(10000);
            mediaPlayer.setVolume(0.3);
            MediaView mediaViewFly = new MediaView(mediaPlayer);
            MediaView mediaViewAttack = new MediaView(mediaPlayerAttack);
            Platform.runLater(() -> {
                root.getChildren().addAll(mediaViewFly, mediaViewAttack, dragon.getImageView());
                AttackEffects.spawn(root, dragon.getImageView());
                hover().play();
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                Log.error("combat", "Interrupted in DragonAttack", e);
            }
            while (!dragon.isDead()){
                Log.trace("combat", dragon + " seeking nearest building");
                EntityBuilding building = moveToward();
                if (dragon.isDead())
                    break;
                attack(building);
            }
            Platform.runLater(() -> {
                hover().stop();
                AttackEffects.unitDeath(root, dragon.getImageView());
                root.getChildren().remove(mediaViewFly);
                root.getChildren().remove(mediaViewAttack);
                mediaPlayer.stop();
                mediaPlayerAttack.stop();
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                Log.error("combat", "Interrupted in DragonAttack", e);
            }
            map.getAttackingHeroes().remove(dragon);
        }
    }
    
    private synchronized EntityBuilding moveToward(){
        double widthLowe = Double.MAX_VALUE;
        double width;
        EntityBuilding building = null;
        for (Entity node : map.getBuildingsMap()){
            if (node instanceof EntityBuilding entityBuilding){
                width = Math.sqrt((Math.pow(dragon.getImageView().getX() - entityBuilding.getImageView().getX(), 2)) + Math.pow(dragon.getImageView().getY() - entityBuilding.getImageView().getY(), 2));
                if(width < widthLowe){
                    widthLowe = width;
                    building = entityBuilding;
                }
            }
        }
        if (building != null){
            EntityBuilding finalBuilding = building;
            Platform.runLater(() -> {
                if (dragon.getImageView().getX() < finalBuilding.getImageView().getX()){
                    show(viewDragonL.getImage());
                } else {
                    show(viewDragonR.getImage());
                }
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                Log.error("combat", "Interrupted in DragonAttack", e);
            }


            Log.trace("combat", dragon + " moving toward " + building);
            MoveTo moveTo = new MoveTo(dragon.getImageView().getX(), dragon.getImageView().getY());
            // hover beside the building so that the fire, not the dragon, lands on it
            ImageView bv = building.getImageView();
            double scale = dragon.getImageView().getFitHeight() / ART_SIZE;
            double reach = (ART_FLAME_MID_X - ART_SIZE / 2) * scale;
            double lift = (ART_FLAME_MID_Y - ART_SIZE / 2) * scale;
            double bcx = bv.getX() + bv.getFitWidth() / 2;
            double bcy = bv.getY() + bv.getFitHeight() / 2;
            boolean right = dragon.getImageView().getImage().equals(viewDragonL.getImage());
            LineTo lineTo = new LineTo(right ? bcx - reach : bcx + reach, bcy - lift);
            Path path = new Path();
            path.getElements().addAll(moveTo, lineTo);
            double travelMs = UnitMotion.travelMillis(dragon, path);
            Transition transition = UnitMotion.walk(dragon, path, travelMs);
            Platform.runLater(transition::play);
            long startTime = System.currentTimeMillis();
            long elapsedTime = 0;
            while (elapsedTime < (long) travelMs) {
                if (dragon.getHp() <= 0){
                    dragon.setDead();
                    break;
                }
                try {
                    wait(300);
                } catch (InterruptedException e) {
                    Log.error("combat", "Interrupted in DragonAttack", e);
                }
                elapsedTime = System.currentTimeMillis() - startTime;
            }
        } else {
            dragon.setDead();
        }
        return building;
    }
    
    private synchronized void attack(EntityBuilding building){
        Platform.runLater(() -> {
            if (dragon.getImageView().getImage().equals(viewDragonR.getImage())){
                show(viewDragonAttackR.getImage());
            } else {
                show(viewDragonAttackL.getImage());
            }
            myNotify();
        });
        try {
            wait();
        } catch (InterruptedException e) {
            Log.error("combat", "Interrupted in DragonAttack", e);
        }
        while (building.getHp() >= 0){
            Log.trace("combat", dragon + " attacking " + building + " (hp=" + building.getHp() + ")");
            if (dragon.getHp() <= 0){
                dragon.setDead();
                break;
            }
            Platform.runLater(mediaPlayerAttack::play);
            Platform.runLater(() -> AttackEffects.flashImpact(root,
                    building.getImageView().getX() + building.getImageView().getFitWidth() / 2,
                    building.getImageView().getY() + building.getImageView().getFitHeight() / 2,
                    Color.web("#FF4500")));
            building.setHp((int)(building.getHp() - (dragon.getDamagePerSecond() * 1.25)));
            Platform.runLater(() -> AttackEffects.pulse(building.getImageView()));
            try {
                wait(1250);
            } catch (InterruptedException e) {
                Log.error("combat", "Interrupted in DragonAttack", e);
            }
            Platform.runLater(mediaPlayerAttack::stop);
        }
        if (!dragon.isDead()){
            map.getBuildingsMap().remove(building);
            Log.trace("combat", dragon + " destroyed " + building);
            Platform.runLater(() -> {
                AttackEffects.destroyBuilding(root, building.getImageView());
                myNotify();
            });
            try {
                wait();
            } catch (InterruptedException e) {
                Log.error("combat", "Interrupted in DragonAttack", e);
            }
        }
    }

    public synchronized void myNotify(){
        notify();
    }
}
