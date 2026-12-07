import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.Toolkit;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import javax.imageio.ImageIO;

/** Native smoke for the installed app on a disposable screen and library. */
public class DesktopParityProbe {
    private final Robot robot;
    private final Rectangle screen;
    private final Process app;
    private final Path evidence;

    private DesktopParityProbe(Path executable, Path evidence) throws Exception {
        this.evidence = evidence;
        Files.createDirectories(evidence);
        screen = new Rectangle(Toolkit.getDefaultToolkit().getScreenSize());
        robot = new Robot();
        robot.setAutoDelay(80);
        app = new ProcessBuilder(executable.toString())
            .redirectErrorStream(true).redirectOutput(evidence.resolve("application.log").toFile()).start();
    }

    private record Photo(Rectangle bounds, BufferedImage image) { }

    private Photo awaitPhoto(Predicate<Rectangle> expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(24).toNanos();
        while (System.nanoTime() < deadline) {
            if (!app.isAlive()) throw new IllegalStateException("NoteLS stopped before its photo appeared");
            BufferedImage image = robot.createScreenCapture(screen);
            Rectangle bounds = photoBounds(image);
            if (bounds != null && expected.test(bounds)) return new Photo(bounds, image);
            Thread.sleep(150);
        }
        throw new IllegalStateException("The visible fixture photo did not reach its expected size");
    }

    private static Rectangle photoBounds(BufferedImage image) {
        int left = image.getWidth(), right = -1, top = image.getHeight(), bottom = -1;
        int rows = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            int pinkStart = 0, pinkEnd = 0, greenStart = 0, greenEnd = 0;
            int mode = 0, start = 0;
            for (int x = 0; x <= image.getWidth(); x++) {
                int rgb = x < image.getWidth() ? image.getRGB(x, y) : 0;
                int red = (rgb >> 16) & 255, g = (rgb >> 8) & 255, blue = rgb & 255;
                boolean pinkPixel = Math.abs(red - 230) <= 25 && Math.abs(g - 15) <= 25 && Math.abs(blue - 112) <= 25;
                boolean greenPixel = Math.abs(red - 30) <= 25 && Math.abs(g - 204) <= 25 && Math.abs(blue - 76) <= 25;
                int next = pinkPixel ? 1 : greenPixel ? 2 : 0;
                if (next != mode) {
                    if (mode == 1 && x - start > pinkEnd - pinkStart) {
                        pinkStart = start;
                        pinkEnd = x;
                    }
                    if (mode == 2 && x - start > greenEnd - greenStart) {
                        greenStart = start;
                        greenEnd = x;
                    }
                    mode = next;
                    start = x;
                }
            }
            int pink = pinkEnd - pinkStart, green = greenEnd - greenStart;
            if (pink >= 45 && green >= 45 && green * 2 >= pink && pink * 2 >= green &&
                greenStart >= pinkEnd && greenStart - pinkEnd <= 6) {
                left = Math.min(left, pinkStart);
                right = Math.max(right, greenEnd - 1);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
                rows++;
            }
        }
        if (rows < 30) return null;
        Rectangle bounds = new Rectangle(left, top, right - left + 1, bottom - top + 1);
        double aspect = (double) bounds.width / bounds.height;
        return aspect >= 3.2 && aspect <= 4.3 ? bounds : null;
    }

    private void capture(String name, BufferedImage image) throws Exception {
        if (!ImageIO.write(image, "png", evidence.resolve(name + ".png").toFile())) {
            throw new IllegalStateException("Could not save an original PNG");
        }
    }

    private void click(int x, int y) {
        robot.mouseMove(x, y);
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
    }

    private void chord(int modifier, int key) {
        robot.keyPress(modifier);
        robot.keyPress(key);
        robot.keyRelease(key);
        robot.keyRelease(modifier);
    }

    private void run() throws Exception {
        Photo home = awaitPhoto(photo -> photo.width >= 150 && photo.width <= 540);
        capture("home", home.image());
        click((int) home.bounds().getCenterX(), (int) home.bounds().getCenterY());
        Photo editor = awaitPhoto(photo -> photo.width > home.bounds().width * 1.3);
        capture("editor", editor.image());
        Rectangle initial = editor.bounds();
        click(initial.x + initial.width - 26, initial.y + 25);
        Thread.sleep(200);
        capture("photo-controls", robot.createScreenCapture(screen));
        System.out.println("Fixture photo: " + initial);
        click(initial.x + 112, initial.y + initial.height + 25);
        Photo resized = awaitPhoto(photo -> photo.width < initial.width * .94 && photo.width > initial.width * .82);
        capture("resized", resized.image());
        robot.mouseMove(resized.bounds().x + 450, resized.bounds().y + resized.bounds().height - 20);
        robot.mouseWheel(7);
        Thread.sleep(350);
        capture("table-inline", robot.createScreenCapture(screen));
        chord(KeyEvent.VK_CONTROL, KeyEvent.VK_S);
        robot.mouseMove(screen.width / 2, screen.height - 120);
        Photo saved = awaitPhoto(photo -> photo.width < home.bounds().width * .94);
        capture("saved-home", saved.image());
        chord(KeyEvent.VK_ALT, KeyEvent.VK_F4);
        if (!app.waitFor(15, TimeUnit.SECONDS) || app.exitValue() != 0) {
            throw new IllegalStateException("NoteLS did not close normally after saving");
        }
    }

    public static void main(String[] args) throws Exception {
        var probe = new DesktopParityProbe(Path.of(args[0]), Path.of(args[1]));
        try {
            probe.run();
        } catch (Exception failure) {
            probe.capture("failure", probe.robot.createScreenCapture(probe.screen));
            throw failure;
        } finally {
            if (probe.app.isAlive()) probe.app.destroy();
        }
    }
}
