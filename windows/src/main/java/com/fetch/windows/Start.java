package com.fetch.windows;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.EventQueue;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JWindow;
import javax.swing.Timer;

/**
 * Where Fetch begins: the bubble with its dots going, in the middle of the screen until the window is there. After an
 * installation the antivirus first reads every library, which can take half a minute, and nothing on the screen looks
 * like a program that doesn't start. This one file is in Java, because even Kotlin's own library would have to be
 * waited for.
 */
public final class Start {
    private static final int SIDE = 104;
    private static final long WAIT = 700;
    /** How long the bubble may lie over a window of ours, in turns of the timer: five seconds. */
    private static final int ENOUGH = 125;

    private static volatile boolean over;
    private static JWindow window;
    private static Timer pulse;
    private static int covered;

    private Start() {}

    public static void main(String[] args) {
        System.setProperty("sun.awt.noerasebackground", "true");
        if (!List.of(args).contains("--hidden")) greet();
        try {
            MainKt.main(args);
        } catch (Throwable e) {
            note(e);
            System.exit(1);
        }
        // Only a second copy gets here, after asking the first one to show itself. The bubble alone would keep it alive
        // for good, on the screen beside the Fetch that runs.
        System.exit(0);
    }

    /** Kinds and places only, in the same file as Pulse's. */
    private static void note(Throwable e) {
        e.printStackTrace();
        try {
            String home = System.getProperty("fetch.home"), data = System.getenv("LOCALAPPDATA");
            File folder = home != null ? new File(home) : new File(data != null ? data : System.getProperty("user.home"), "Fetch");
            StringBuilder s = new StringBuilder(LocalDateTime.now().withNano(0) + " Fetch didn't start\n");
            for (Throwable c = e; c != null; c = c.getCause()) {
                s.append("  ").append(c.getClass().getName()).append('\n');
                for (StackTraceElement at : c.getStackTrace()) s.append("    at ").append(at).append('\n');
            }
            Files.writeString(new File(folder, "errors.txt").toPath(), s, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignored) { }
    }

    /** Whatever else may go wrong: a bubble over a window that is long there only stands in the way. */
    private static void look() {
        boolean there = false;
        for (Frame f : Frame.getFrames()) there |= f.isShowing();
        covered = there ? covered + 1 : 0;
        if (covered > ENOUGH) done();
    }

    /**
     * Everything is made here and now: once the rest begins to load, no class of ours can be read before the
     * antivirus is through with the library in front of it.
     */
    private static void greet() {
        long began = System.nanoTime();
        try {
            Face face = new Face();
            JWindow made = new JWindow();
            made.setBackground(new Color(0, 0, 0, 0));
            made.setFocusableWindowState(false);
            made.getContentPane().add(face);
            made.setSize(SIDE, SIDE);
            made.setLocationRelativeTo(null);
            Timer timer = new Timer(40, e -> { face.repaint(); look(); });
            Runnable open = () -> {
                if (over) { made.dispose(); return; }
                window = made;
                pulse = timer;
                made.setVisible(true);
                timer.start();
            };
            Thread t = new Thread(() -> {
                // Only for those who wait.
                try { Thread.sleep(Math.max(0, WAIT - (System.nanoTime() - began) / 1_000_000)); } catch (InterruptedException e) { return; }
                EventQueue.invokeLater(open);
            }, "greeting");
            t.setDaemon(true);
            t.start();
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    /** The window is there, or none will come. */
    public static void done() {
        over = true;
        EventQueue.invokeLater(() -> {
            if (pulse != null) pulse.stop();
            if (window != null) window.dispose();
            pulse = null;
            window = null;
        });
    }

    /** The same drawing as the app's icon, see Mark.kt. */
    static final class Face extends JComponent {
        private final long since = System.nanoTime();
        private final Path2D outline = new Path2D.Double();

        Face() {
            outline.moveTo(40, 32); outline.lineTo(68, 32); outline.curveTo(74.6, 32, 80, 37.4, 80, 44);
            outline.lineTo(80, 56); outline.curveTo(80, 62.6, 74.6, 68, 68, 68); outline.lineTo(47, 68);
            outline.lineTo(35, 77); outline.lineTo(35, 66.9); outline.curveTo(30.8, 65, 28, 60.8, 28, 56);
            outline.lineTo(28, 44); outline.curveTo(28, 37.4, 33.4, 32, 40, 32); outline.closePath();
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D d = (Graphics2D) g.create();
            d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            d.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            double w = getWidth();
            d.setColor(Color.BLACK);
            d.fill(new RoundRectangle2D.Double(0, 0, w, w, w * .44, w * .44));
            d.translate(w * .25, w * .265);
            d.scale(w * .5 / 56, w * .5 / 56);
            d.translate(-26, -26.5);
            d.setColor(new Color(0xEDEDED));
            d.setStroke(new BasicStroke(4.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            d.draw(outline);
            double t = (System.nanoTime() - since) / 1e9;
            for (int i = 0; i < 3; i++) {
                double light = .28 + .72 * Math.max(0, Math.sin(t * 4.2 - i * .9));
                d.setColor(new Color(237, 237, 237, (int) (light * 255)));
                d.fill(new Ellipse2D.Double(42 + 12 * i - 3.6, 50 - 3.6, 7.2, 7.2));
            }
            d.dispose();
        }
    }
}
