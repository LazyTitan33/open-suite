package opensuite.repeater;

import opensuite.testkit.Expect;
import opensuite.testkit.Harness;

/** The WebSocket tab's reading of its target URL. */
public final class WebSocketTabTest {

    public void run() {
        Harness.suite("websocket tab");

        Harness.test("only ws and wss URLs with a host are accepted", () -> {
            Expect.equal(String.valueOf(WebSocketTab.webSocketUri("ws://a.test:8080/socket?x=1")),
                    "ws://a.test:8080/socket?x=1", "ws with a path");
            Expect.equal(String.valueOf(WebSocketTab.webSocketUri("WSS://a.test/x")), "WSS://a.test/x", "wss, in any case");
            Expect.isTrue(WebSocketTab.webSocketUri("http://a.test/") == null, "http is not a WebSocket");
            Expect.isTrue(WebSocketTab.webSocketUri("ws:///path") == null, "a host is required");
            Expect.isTrue(WebSocketTab.webSocketUri("not a url") == null, "garbage is refused");
            Expect.isTrue(WebSocketTab.webSocketUri(null) == null, "null is refused");
        });
    }
}
