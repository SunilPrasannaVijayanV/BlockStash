package backend.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

public class DeleteHandler implements HttpHandler {

    private static final String MASTER_HOST = "localhost";
    private static final int MASTER_PORT = 9000;

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        // CORS support
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, OPTIONS, DELETE");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");

        if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        if (!exchange.getRequestMethod().equalsIgnoreCase("GET") && !exchange.getRequestMethod().equalsIgnoreCase("DELETE")) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        // Parse filename query parameter
        String query = exchange.getRequestURI().getRawQuery();
        String filename = null;
        if (query != null) {
            for (String param : query.split("&")) {
                String[] pair = param.split("=");
                if (pair.length > 1 && "file".equals(pair[0])) {
                    filename = sanitizeFilename(java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8.toString()));
                }
            }
        }

        if (filename == null || filename.trim().isEmpty()) {
            sendResponse(exchange, 400, "Missing 'file' parameter");
            return;
        }

        try {
            // 1. Send delete command to Master
            String masterResponse = sendMasterCommand("DELETE_FILE " + filename);
            if (masterResponse == null || masterResponse.startsWith("ERROR")) {
                sendResponse(exchange, 404, "File not found or already deleted");
                return;
            }

            // Response pattern: SUCCESS chunk1:port1,port2;chunk2:port3,port4...
            String metadata = masterResponse.substring(8); // Strip "SUCCESS "
            
            if (!metadata.trim().isEmpty()) {
                String[] entries = metadata.split(";");
                for (String entry : entries) {
                    String[] parts = entry.split(":");
                    String chunkName = parts[0];
                    String[] ports = parts[1].split(",");

                    // Send delete command to each DataNode that stores this chunk
                    for (String portStr : ports) {
                        if (portStr.trim().isEmpty()) continue;
                        int dnPort = Integer.parseInt(portStr);
                        deleteChunkFromDataNode(dnPort, chunkName);
                    }
                }
            }

            sendResponse(exchange, 200, "File deleted successfully from distributed cluster");

        } catch (Exception e) {
            e.printStackTrace();
            sendResponse(exchange, 500, "Server Error: " + e.getMessage());
        }
    }

    private void deleteChunkFromDataNode(int port, String chunkName) {
        try (Socket socket = new Socket("localhost", port);
             DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
             DataInputStream dis = new DataInputStream(socket.getInputStream())) {

            dos.writeUTF("DELETE_CHUNK " + chunkName);
            String response = dis.readUTF();
            System.out.println("Delete chunk " + chunkName + " on port " + port + ": " + response);

        } catch (IOException e) {
            System.err.println("Failed to contact DataNode " + port + " to delete chunk " + chunkName + ": " + e.getMessage());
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

    private String sanitizeFilename(String filename) {
        filename = filename.replace('\\', '/');
        String[] parts = filename.split("/");
        java.util.List<String> cleanParts = new java.util.ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty() || ".".equals(p) || "..".equals(p)) continue;
            String clean = p.replaceAll("[^a-zA-Z0-9_\\-\\.]", "");
            if (!clean.isEmpty()) cleanParts.add(clean);
        }
        return String.join("/", cleanParts);
    }

    private void sendResponse(HttpExchange exchange, int status, String msg) throws IOException {
        byte[] response = msg.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, response.length);
        OutputStream os = exchange.getResponseBody();
        os.write(response);
        os.close();
    }
}
