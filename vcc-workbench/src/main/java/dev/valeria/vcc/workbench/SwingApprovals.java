package dev.valeria.vcc.workbench;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Dimension;
import java.awt.GraphicsEnvironment;
import java.util.concurrent.atomic.AtomicBoolean;

/** The Allow/Deny window. Always on top, Deny is the default button, no answer in 120 s counts as Deny. */
public final class SwingApprovals implements Approvals {
    private static final int TIMEOUT_SECONDS = 120;

    @Override public boolean ask(String title, String body) {
        if (GraphicsEnvironment.isHeadless()) return false;
        AtomicBoolean allowed = new AtomicBoolean(false);
        try {
            SwingUtilities.invokeAndWait(() -> allowed.set(show(title, body)));
        } catch (Exception e) {
            return false;
        }
        return allowed.get();
    }

    private static boolean show(String title, String body) {
        JTextArea text = new JTextArea(body + "\n\nNo answer in " + TIMEOUT_SECONDS + " seconds counts as Deny.");
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setColumns(60);
        JScrollPane scroll = new JScrollPane(text);
        scroll.setPreferredSize(new Dimension(560, 240));
        JButton allow = new JButton("Allow");
        JButton deny = new JButton("Deny");
        JOptionPane pane = new JOptionPane(scroll, JOptionPane.WARNING_MESSAGE, JOptionPane.DEFAULT_OPTION, null,
                new Object[]{allow, deny}, deny);
        JDialog dialog = pane.createDialog("VCC workbench: " + title);
        allow.addActionListener(e -> { pane.setValue(allow); dialog.dispose(); });
        deny.addActionListener(e -> { pane.setValue(deny); dialog.dispose(); });
        dialog.setAlwaysOnTop(true);
        dialog.getRootPane().setDefaultButton(deny);
        Timer timeout = new Timer(TIMEOUT_SECONDS * 1000, e -> { pane.setValue(deny); dialog.dispose(); });
        timeout.setRepeats(false);
        timeout.start();
        dialog.setVisible(true); // modal: returns when closed
        timeout.stop();
        dialog.dispose();
        return pane.getValue() == allow;
    }
}
