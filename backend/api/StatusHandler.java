package backend.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class StatusHandler implements HttpHandler {

    private static final String MASTER_HOST = "localhost";
    private static final int MASTER_PORT = 9000;

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        // CORS support
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");
        exchange.getResponseHeaders().add("Content-Type", "application/json");

        if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        try {
            // 1. Get active nodes
            String nodesResponse = sendMasterCommand("GET_ACTIVE_NODES");
            List<String> activeNodes = new ArrayList<>();
            if (nodesResponse != null && nodesResponse.startsWith("SUCCESS")) {
                String parts = nodesResponse.substring(7).trim(); // Strip "SUCCESS"
                if (!parts.isEmpty()) {
                    activeNodes.addAll(Arrays.asList(parts.split(",")));
                }
            }

            // 2. Get file list
            String filesResponse = sendMasterCommand("GET_FILES_LIST");
            List<String> files = new ArrayList<>();
            if (filesResponse != null && filesResponse.startsWith("SUCCESS")) {
                String parts = filesResponse.substring(7).trim(); // Strip "SUCCESS"
                if (!parts.isEmpty()) {
                    files.addAll(Arrays.asList(parts.split(",")));
                }
            }

            // 3. Assemble JSON response
            StringBuilder json = new StringBuilder();
            json.append("{");
            
            // activeNodes
            json.append("\"activeNodes\":[");
            for (int i = 0; i < activeNodes.size(); i++) {
                json.append(activeNodes.get(i));
                if (i < activeNodes.size() - 1) {
                    json.append(",");
                }
            }
            json.append("],");

            // files
            json.append("\"files\":[");
            for (int i = 0; i < files.size(); i++) {
                json.append("\"").append(files.get(i)).append("\"");
                if (i < files.size() - 1) {
                    json.append(",");
                }
            }
            json.append("]");
            
            json.append("}");

            byte[] jsonBytes = json.toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, jsonBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(jsonBytes);
            }

        } catch (Exception e) {
            e.printStackTrace();
            byte[] errBytes = ("{\"error\":\"" + e.getMessage() + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, errBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(errBytes);
            }
        }
    }

    private String sendMasterCommand(String cmd) throws IOException {
        try (Socket socket = new Socket(MASTER_HOST, MASTER_PORT);
             PrintWriter out = new PrintWriter(socket.getOutputStream(), true);
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()))) {
            out.println(cmd);
            return in.readLine();
        }
    }
}
