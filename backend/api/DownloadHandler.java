package backend.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;

public class DownloadHandler implements HttpHandler {

    private static final String MASTER_HOST = "localhost";
    private static final int MASTER_PORT = 9000;

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        // CORS support
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");

        if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        if (!exchange.getRequestMethod().equalsIgnoreCase("GET")) {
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
            // 1. Ask Master for file metadata
            String masterResponse = sendMasterCommand("GET_FILE_METADATA " + filename);
            if (masterResponse == null || masterResponse.startsWith("ERROR")) {
                sendResponse(exchange, 404, "File not found in distributed cluster");
                return;
            }

            // Response pattern: SUCCESS chunk1:hash1:port1,port2;chunk2:hash2:port3,port4...
            String metadata = masterResponse.substring(8); // Strip "SUCCESS "
            if (metadata.trim().isEmpty()) {
                sendResponse(exchange, 404, "File is empty or holds no chunks");
                return;
            }

            String[] chunkEntries = metadata.split(";");
            ByteArrayOutputStream fileAssembly = new ByteArrayOutputStream();

            for (String entry : chunkEntries) {
                // Parse entry: chunkName:hash:ports
                String[] parts = entry.split(":");
                String chunkName = parts[0];
                String expectedHash = parts[1];
                String[] ports = parts[2].split(",");

                byte[] chunkData = null;
                boolean chunkRetrieved = false;

                // Try each replica port in sequence
                for (String portStr : ports) {
                    if (portStr.trim().isEmpty()) continue;
                    int dnPort = Integer.parseInt(portStr);
                    System.out.println("Attempting read of chunk " + chunkName + " from DataNode on port " + dnPort);

                    try {
                        chunkData = readChunkFromDataNode(dnPort, chunkName);
                        // Verify checksum
                        String actualHash = calculateSHA256(chunkData);
                        if (actualHash.equalsIgnoreCase(expectedHash)) {
                            chunkRetrieved = true;
                            break; // Successfully retrieved and verified!
                        } else {
                            System.err.println("Integrity mismatch on DataNode port " + dnPort + " for " + chunkName);
                        }
                    } catch (Exception e) {
                        System.err.println("Failed to read from DataNode " + dnPort + ": " + e.getMessage());
                    }
                }

                if (!chunkRetrieved) {
                    throw new IOException("Unable to retrieve healthy copy of chunk " + chunkName + " from any replica DataNode");
                }

                fileAssembly.write(chunkData);
            }

            byte[] fullFileBytes = fileAssembly.toByteArray();

            // Set headers for download
            exchange.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"" + filename + "\"");
            exchange.getResponseHeaders().add("Content-Type", "application/octet-stream");
            exchange.sendResponseHeaders(200, fullFileBytes.length);

            try (OutputStream os = exchange.getResponseBody()) {
                os.write(fullFileBytes);
            }

            System.out.println("Served assembled file: " + filename + " (" + fullFileBytes.length + " bytes)");

        } catch (Exception e) {
            e.printStackTrace();
            sendResponse(exchange, 500, "Error assembling download: " + e.getMessage());
        }
    }

    private byte[] readChunkFromDataNode(int port, String chunkName) throws IOException {
        try (Socket socket = new Socket("localhost", port);
             DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
             DataInputStream dis = new DataInputStream(socket.getInputStream())) {

            dos.writeUTF("READ_CHUNK " + chunkName);
            String response = dis.readUTF();

            if (response.startsWith("SUCCESS")) {
                int len = Integer.parseInt(response.split(" ")[1]);
                byte[] data = new byte[len];
                dis.readFully(data);
                return data;
            } else {
                throw new IOException("DataNode error response: " + response);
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

    private String calculateSHA256(byte[] data) throws NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(data);
        StringBuilder hexString = new StringBuilder();
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) hexString.append('0');
            hexString.append(hex);
        }
        return hexString.toString();
    }

    private void sendResponse(HttpExchange exchange, int status, String msg) throws IOException {
        byte[] response = msg.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, response.length);
        OutputStream os = exchange.getResponseBody();
        os.write(response);
        os.close();
    }
}
