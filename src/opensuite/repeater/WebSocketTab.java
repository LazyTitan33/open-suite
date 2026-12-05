package opensuite.repeater;

import opensuite.core.NetworkConfig;
import opensuite.ui.Theme;
import opensuite.ui.Ui;

import javax.swing.*;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.CompletionStage;

/**
 * A Repeater tab for a WebSocket endpoint: connect to a ws:// or wss:// URL,
 * send text frames and read the transcript. The connection is closed when the
 * tab is.
 */
public class WebSocketTab extends JPanel {

    /** The transcript is trimmed from the front past this many characters. */
    private static final int MAX_TRANSCRIPT = 400_000;

    private final JTextField urlField;
    private final JButton connect = Ui.primaryButton("Connect", "Open the WebSocket connection");
    private final JLabel status = Ui.label("Not connected");
    private final JTextArea transcript = new JTextArea();
    private final JTextArea composer = new JTextArea(3, 40);
    private final JButton send = Ui.button("Send", "Send the text as one WebSocket message");
    private HttpClient http;
    private volatile WebSocket socket;

    public WebSocketTab(String url) {
        super(new BorderLayout());
        urlField = Ui.field(url == null || url.isBlank() ? "ws://" : url);

        JPanel target = new JPanel(new BorderLayout(6, 0));
        target.setBorder(Ui.pad(8, 10, 8, 10));
        target.add(urlField, BorderLayout.CENTER);
        JPanel right = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        right.setOpaque(false);
        right.add(connect);
        right.add(status);
        target.add(right, BorderLayout.EAST);
        add(target, BorderLayout.NORTH);

        transcript.setEditable(false);
        transcript.setFont(Ui.MONO);
        transcript.setLineWrap(true);
        transcript.setWrapStyleWord(false);
        transcript.setBackground(Theme.CONTENT);
        JScrollPane transcriptScroll = Ui.scroll(transcript);

        composer.setFont(Ui.MONO);
        composer.setLineWrap(true);
        composer.setTabSize(4);
        JScrollPane composerScroll = Ui.scroll(composer);
        JPanel hint = new JPanel(new BorderLayout());
        hint.setOpaque(false);
        hint.add(Ui.label("Ctrl+Enter sends one message"), BorderLayout.WEST);
        hint.add(send, BorderLayout.EAST);
        JPanel bottom = new JPanel(new BorderLayout(0, 4));
        bottom.setBorder(Ui.pad(6, 10, 8, 10));
        bottom.add(composerScroll, BorderLayout.CENTER);
        bottom.add(hint, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, transcriptScroll, bottom);
        split.setResizeWeight(0.75);
        split.setBorder(null);
        add(split, BorderLayout.CENTER);

        send.setEnabled(false);
        connect.addActionListener(e -> connectOrClose());
        send.addActionListener(e -> sendFrame());
        urlField.addActionListener(e -> { if (socket == null) connectOrClose(); });
        composer.getInputMap().put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ENTER,
                Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx()), "send");
        composer.getActionMap().put("send", new AbstractAction() {
            @Override public void actionPerformed(java.awt.event.ActionEvent e) { sendFrame(); }
        });
    }

    /** The URL the tab is set to, for saving with the tab. */
    public String url() { return urlField.getText(); }

    /** The transcript as text, for saving with the tab. */
    public String transcript() { return transcript.getText(); }

    /** Put a saved transcript back, without connecting. */
    public void setTranscript(String text) {
        transcript.setText(text == null ? "" : text);
        transcript.setCaretPosition(transcript.getDocument().getLength());
    }

    /**
     * The URI of a ws:// or wss:// URL, or null when the text is not one. The
     * scheme is kept as typed; a host is required.
     */
    static URI webSocketUri(String typed) {
        if (typed == null) return null;
        URI uri;
        try { uri = URI.create(typed.trim()); }
        catch (IllegalArgumentException e) { return null; }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("ws") && !scheme.equals("wss")) return null;
        return uri.getHost() == null ? null : uri;
    }

    private void connectOrClose() {
        if (socket != null) { close(); return; }
        URI uri = webSocketUri(urlField.getText());
        if (uri == null) { status.setText("Enter a ws:// or wss:// URL with a host"); return; }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        connect.setEnabled(false);
        status.setText("Connecting...");
        try {
            HttpClient.Builder b = HttpClient.newBuilder();
            // The suite's own TLS setup: trusting every certificate unless
            // "Verify upstream TLS" is on, with any client certificate for the host.
            if (scheme.equals("wss")) b.sslContext(NetworkConfig.context(uri.getHost()));
            http = b.build();
        } catch (Exception noTlsContext) {
            http = HttpClient.newHttpClient();
        }
        http.newWebSocketBuilder().buildAsync(uri, new Listener()).whenComplete((ws, err) ->
            SwingUtilities.invokeLater(() -> {
                connect.setEnabled(true);
                if (err != null) {
                    status.setText("Could not connect: " + cause(err));
                    append("--- could not connect: " + cause(err) + " ---");
                    return;
                }
                socket = ws;
                connect.setText("Disconnect");
                send.setEnabled(true);
                status.setText("Connected to " + uri.getHost());
                append("--- connected to " + uri + " ---");
            }));
    }

    /** Close the connection from this side; the transcript notes what the other side says. */
    private void close() {
        WebSocket s = socket;
        socket = null;
        send.setEnabled(false);
        connect.setText("Connect");
        connect.setEnabled(true);
        status.setText("Disconnected");
        if (s == null) return;
        if (s.isOutputClosed()) s.abort();
        else s.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }

    @Override public void removeNotify() {
        WebSocket s = socket;
        socket = null;
        if (s != null) s.abort();
        super.removeNotify();
    }

    private void sendFrame() {
        WebSocket s = socket;
        if (s == null) return;
        String text = composer.getText();
        if (text.isEmpty()) return;
        append("→ " + text);
        s.sendText(text, true).whenComplete((r, err) -> {
            if (err != null) SwingUtilities.invokeLater(() -> append("--- send failed: " + cause(err) + " ---"));
        });
        composer.setText("");
        composer.requestFocusInWindow();
    }

    /** Add a line to the transcript, trimming the oldest text so a long session stays bounded. */
    private void append(String line) {
        transcript.append(line + "\n");
        int over = transcript.getDocument().getLength() - MAX_TRANSCRIPT;
        if (over > 0) {
            try { transcript.getDocument().remove(0, over); }
            catch (javax.swing.text.BadLocationException ignored) { }
        }
        transcript.setCaretPosition(transcript.getDocument().getLength());
    }

    /** The connection state after the other side closed or failed, on the event thread. */
    private void ended(WebSocket ws, String why) {
        if (socket != ws) return;   // an event from a connection that has been replaced
        socket = null;
        send.setEnabled(false);
        connect.setText("Connect");
        connect.setEnabled(true);
        status.setText(why);
        append("--- " + why + " ---");
    }

    private static String cause(Throwable t) {
        while ((t instanceof java.util.concurrent.CompletionException
                || t instanceof java.util.concurrent.ExecutionException) && t.getCause() != null) t = t.getCause();
        return t.toString();
    }

    /** Frames from the server: text is shown whole, binary as its length and base64. */
    private final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();
        private final ByteArrayOutputStream binary = new ByteArrayOutputStream();

        @Override public void onOpen(WebSocket ws) { ws.request(1); }

        @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            text.append(data);
            if (last) {
                String whole = text.toString();
                text.setLength(0);
                SwingUtilities.invokeLater(() -> append("← " + whole));
            }
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onBinary(WebSocket ws, ByteBuffer data, boolean last) {
            byte[] part = new byte[data.remaining()];
            data.get(part);
            binary.writeBytes(part);
            if (last) {
                byte[] whole = binary.toByteArray();
                binary.reset();
                String encoded = Base64.getEncoder().encodeToString(whole);
                SwingUtilities.invokeLater(() -> append("← [" + whole.length + " binary bytes, base64] " + encoded));
            }
            ws.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            String why = "Closed" + (code == 0 ? "" : " (" + code + (reason == null || reason.isEmpty() ? "" : " " + reason) + ")");
            SwingUtilities.invokeLater(() -> ended(ws, why));
            return null;
        }

        @Override public void onError(WebSocket ws, Throwable error) {
            SwingUtilities.invokeLater(() -> ended(ws, "Error: " + cause(error)));
        }
    }
}
