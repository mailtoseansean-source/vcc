package dev.valeria.vcc.workbench;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.WindowConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The Allow/Deny window, run as its own program by {@link WindowApprovals}.
 * Usage: ApprovalWindow <question file: title on line 1, body after>. Exit 73 = Allow; any other exit (Deny, no answer,
 * a crash) means Deny.
 * A normal window with a taskbar button, always on top, Deny focused, closes as Deny after 120 seconds.
 */
public final class ApprovalWindow {
    static final int TIMEOUT_SECONDS = 120;
    /** The only exit code that means Allow. 0 and 1 never do: a crashed window program can end with either. */
    public static final int ALLOW_EXIT_CODE = 73;

    private ApprovalWindow() {}

    public static void main(String[] args) {
        // Any failure anywhere ends the program as Deny.
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            System.err.println("[vcc-workbench] Allow window failed: " + e);
            Runtime.getRuntime().halt(1);
        });
        try {
            run(args);
        } catch (Throwable e) {
            System.err.println("[vcc-workbench] Allow window failed: " + e);
            Runtime.getRuntime().halt(1);
        }
    }

    private static void run(String[] args) throws Exception {
        String text = Files.readString(Path.of(args[0]), StandardCharsets.UTF_8);
        int nl = text.indexOf('\n');
        String title = nl < 0 ? text : text.substring(0, nl);
        String body = nl < 0 ? "" : text.substring(nl + 1);
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // default look is fine
        }
        SwingUtilities.invokeAndWait(() -> show(title, body));
    }

    private static boolean clickGuard() {
        try {
            return (boolean) Class.forName("dev.valeria.vcc.workbench.win.PhysicalClickGuard").getMethod("install").invoke(null);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean physical(String windowTitle, java.awt.Rectangle button, double scale) {
        try {
            return (boolean) Class.forName("dev.valeria.vcc.workbench.win.PhysicalClickGuard")
                    .getMethod("consumeRealClickInside", String.class, java.awt.Rectangle.class, double.class).invoke(null, windowTitle, button, scale);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void show(String title, String body) {
        // A random tag in the title, so the click check finds exactly this window.
        String windowTitle = "VCC workbench: " + title + "  [" + Long.toHexString(new java.security.SecureRandom().nextLong() & 0xffffffL) + "]";
        JFrame frame = new JFrame(windowTitle);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        long[] shownAt = {0}; // 0 until the window is really on screen; Allow does nothing before that
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { System.exit(1); }
            @Override public void windowOpened(WindowEvent e) { shownAt[0] = System.nanoTime(); }
        });

        JLabel heading = new JLabel(title);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 18f));
        heading.setBorder(BorderFactory.createEmptyBorder(14, 16, 6, 16));

        JTextArea text = new JTextArea(body);
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        text.setCaretPosition(0);
        JScrollPane scroll = new JScrollPane(text);
        scroll.setPreferredSize(new Dimension(680, 360));
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 16));

        JLabel countdown = new JLabel();
        countdown.setBorder(BorderFactory.createEmptyBorder(0, 16, 0, 0));
        JButton deny = new JButton("Deny");
        JButton allow = new JButton("Allow");
        deny.setPreferredSize(new Dimension(110, 34));
        allow.setPreferredSize(new Dimension(110, 34));
        deny.addActionListener(e -> System.exit(1));
        // Allow takes only a real mouse click: never the keyboard, and never a click that Windows marks as made by
        // software (automation, remote control, Claude's own computer-use tools). If that can't be checked, Allow is off.
        allow.setFocusable(false);
        boolean guard = clickGuard();
        allow.setEnabled(guard);
        if (!guard) allow.setToolTipText("Allow is off: this PC can't tell a real click from an automated one here.");
        allow.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                if (!allow.isEnabled() || !allow.contains(e.getPoint()) || e.getButton() != java.awt.event.MouseEvent.BUTTON1) return;
                java.awt.Rectangle r = javax.swing.SwingUtilities.convertRectangle(allow.getParent(), allow.getBounds(), frame.getRootPane());
                double scale = frame.getGraphicsConfiguration().getDefaultTransform().getScaleX();
                boolean real = physical(windowTitle, r, scale);
                if (shownAt[0] == 0 || System.nanoTime() - shownAt[0] < 1_000_000_000L) { // a click already on its way when the window popped up
                    countdown.setText("The window just opened. Read it, then click Allow.");
                    return;
                }
                if (real) System.exit(ALLOW_EXIT_CODE);
                countdown.setText("That click didn't come from your mouse on this button. Click Allow again with your mouse.");
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 12));
        buttons.add(deny);
        buttons.add(allow);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(countdown, BorderLayout.WEST);
        bottom.add(buttons, BorderLayout.EAST);

        frame.getContentPane().add(heading, BorderLayout.NORTH);
        frame.getContentPane().add(scroll, BorderLayout.CENTER);
        frame.getContentPane().add(bottom, BorderLayout.SOUTH);
        frame.getRootPane().setDefaultButton(deny);
        frame.pack();
        frame.setLocationRelativeTo(null);
        frame.setAlwaysOnTop(true);

        int[] left = {TIMEOUT_SECONDS};
        countdown.setText("No answer in " + left[0] + " s counts as Deny.");
        Timer tick = new Timer(1000, e -> {
            left[0]--;
            countdown.setText("No answer in " + left[0] + " s counts as Deny.");
            if (left[0] <= 0) System.exit(1);
        });
        tick.start();

        frame.setVisible(true);
        frame.toFront();
        deny.requestFocusInWindow();
    }
}
