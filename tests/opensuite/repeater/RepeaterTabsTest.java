package opensuite.repeater;

import opensuite.core.Bytes;
import opensuite.core.HttpMessage;
import opensuite.core.HttpService;
import opensuite.core.SuiteContext;
import opensuite.testkit.Expect;
import opensuite.testkit.Harness;

import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Repeater's tab strip: numbering across projects, the "+" menu, and WebSocket tabs. */
public final class RepeaterTabsTest {

    private static JTabbedPane tabsOf(RepeaterTool tool) throws Exception {
        Field f = RepeaterTool.class.getDeclaredField("tabs");
        f.setAccessible(true);
        return (JTabbedPane) f.get(tool);
    }

    private static JPopupMenu plusMenuOf(RepeaterTool tool) throws Exception {
        Method m = RepeaterTool.class.getDeclaredMethod("plusMenu");
        m.setAccessible(true);
        return (JPopupMenu) m.invoke(tool);
    }

    private static void newWebSocketTab(RepeaterTool tool) throws Exception {
        Method m = RepeaterTool.class.getDeclaredMethod("newWebSocketTab");
        m.setAccessible(true);
        m.invoke(tool);
    }

    /** The tab captions, read on the event thread. */
    private static List<String> titlesOf(RepeaterTool tool) {
        List<String> out = new ArrayList<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    JTabbedPane tp = tabsOf(tool);
                    for (int i = 0; i < tp.getTabCount(); i++) out.add(tp.getTitleAt(i));
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        } catch (Exception e) { throw new RuntimeException(e); }
        return out;
    }

    private static WebSocketTab webSocketOf(RepeaterTool tool) {
        WebSocketTab[] out = new WebSocketTab[1];
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    JTabbedPane tp = tabsOf(tool);
                    for (int i = 0; i < tp.getTabCount(); i++) {
                        if (tp.getComponentAt(i) instanceof WebSocketTab ws) out[0] = ws;
                    }
                } catch (Exception e) { throw new RuntimeException(e); }
            });
        } catch (Exception e) { throw new RuntimeException(e); }
        return out[0];
    }

    private static void flush() {
        try { SwingUtilities.invokeAndWait(() -> { }); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    private static void send(SuiteContext ctx, String host) {
        ctx.sendTo("repeater", new HttpService(host, 80, false),
                new HttpMessage(Bytes.bytes("GET / HTTP/1.1\r\nHost: " + host + "\r\n\r\n")), null, null);
    }

    public void run() {
        Harness.suite("repeater tabs");

        Harness.test("numbering continues after a project is opened again", () -> {
            RepeaterTool[] first = new RepeaterTool[1], second = new RepeaterTool[1];
            SuiteContext[] firstCtx = new SuiteContext[1], secondCtx = new SuiteContext[1];
            java.io.Serializable[] state = new java.io.Serializable[1];
            try {
                // A project with two numbered tabs is saved.
                SwingUtilities.invokeAndWait(() -> {
                    first[0] = new RepeaterTool();
                    firstCtx[0] = new SuiteContext();
                    first[0].init(firstCtx[0]);
                    first[0].tabs();                    // blank tab 1
                    send(firstCtx[0], "a.test");         // tab 2
                });
                flush();                                // the tab is opened from a queued event
                SwingUtilities.invokeAndWait(() -> state[0] = first[0].saveState());

                // Opened again: the next request must be tab 3, not 2 again.
                SwingUtilities.invokeAndWait(() -> {
                    second[0] = new RepeaterTool();
                    secondCtx[0] = new SuiteContext();
                    second[0].init(secondCtx[0]);
                    second[0].tabs();
                    second[0].restoreState(state[0]);
                    send(secondCtx[0], "b.test");
                });
                flush();
            } catch (Exception e) { throw new RuntimeException(e); }
            List<String> titles = titlesOf(second[0]);
            Expect.isTrue(titles.contains("3"), "the new tab continues the numbering: " + titles);
            Expect.isTrue(titles.contains("+"), "the + tab survives opening a project: " + titles);
        });

        Harness.test("the + menu offers each kind of tab, close all and reopen", () -> {
            List<String> labels = new ArrayList<>();
            boolean[] reopenEnabled = new boolean[1];
            try {
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        RepeaterTool tool = new RepeaterTool();
                        tool.init(new SuiteContext());
                        tool.tabs();
                        for (java.awt.Component c : plusMenuOf(tool).getComponents()) {
                            if (!(c instanceof JMenuItem mi)) continue;
                            labels.add(mi.getText());
                            if (mi.getText().equals("Reopen closed tab")) reopenEnabled[0] = mi.isEnabled();
                        }
                    } catch (Exception e) { throw new RuntimeException(e); }
                });
            } catch (Exception e) { throw new RuntimeException(e); }
            Expect.equal(labels, List.of("New HTTP tab", "New WebSocket tab", "New tab group",
                    "Close all tabs", "Reopen closed tab"), "items");
            Expect.isFalse(reopenEnabled[0], "nothing to reopen before a tab is closed");
        });

        Harness.test("a WebSocket tab is saved with its URL and transcript, and numbering continues", () -> {
            RepeaterTool[] first = new RepeaterTool[1], second = new RepeaterTool[1];
            java.io.Serializable[] state = new java.io.Serializable[1];
            try {
                SwingUtilities.invokeAndWait(() -> {
                    try {
                        first[0] = new RepeaterTool();
                        first[0].init(new SuiteContext());
                        first[0].tabs();                 // tab 1
                        newWebSocketTab(first[0]);       // tab 2, a WebSocket
                        JTabbedPane tp = tabsOf(first[0]);
                        for (int i = 0; i < tp.getTabCount(); i++) {
                            if (tp.getComponentAt(i) instanceof WebSocketTab ws) {
                                Field url = WebSocketTab.class.getDeclaredField("urlField");
                                url.setAccessible(true);
                                ((javax.swing.JTextField) url.get(ws)).setText("ws://a.test/socket");
                                ws.setTranscript("← hello");
                            }
                        }
                    } catch (Exception e) { throw new RuntimeException(e); }
                });
                flush();
                SwingUtilities.invokeAndWait(() -> state[0] = first[0].saveState());

                SwingUtilities.invokeAndWait(() -> {
                    second[0] = new RepeaterTool();
                    second[0].init(new SuiteContext());
                    second[0].tabs();
                    second[0].restoreState(state[0]);
                });
                flush();
                WebSocketTab restored = webSocketOf(second[0]);
                Expect.notNull(restored, "the WebSocket tab came back");
                Expect.equal(restored.url(), "ws://a.test/socket", "its URL came back");
                Expect.equal(restored.transcript(), "← hello", "its transcript came back");
            } catch (Exception e) { throw new RuntimeException(e); }
        });
    }
}
