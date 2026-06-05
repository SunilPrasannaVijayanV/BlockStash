package backend.api;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UploadHandler implements HttpHandler {

    private static final int CHUNK_SIZE = 1 * 1024 * 1024; // 1MB chunks
    private static final String MASTER_HOST = "localhost";
    private static final int MASTER_PORT = 9000;

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        // CORS support
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().add("Access-Control-Allow-Methods", "POST, OPTIONS");
        exchange.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type");

        if (exchange.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            exchange.sendResponseHeaders(204, -1);
            return;
        }

        if (!exchange.getRequestMethod().equalsIgnoreCase("POST")) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        try {
            // Read raw body bytes
            InputStream is = exchange.getRequestBody();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = is.read(buffer)) != -1) {
                baos.write(buffer, 0, bytesRead);
            }
            byte[] rawBody = baos.toByteArray();

            if (rawBody.length == 0) {
                sendResponse(exchange, 400, "Empty request body");
                return;
            }

            // Extract boundary
            int firstCrlf = findSequence(rawBody, new byte[]{13, 10}, 0);
            if (firstCrlf == -1) {
                sendResponse(exchange, 400, "Malformed multipart form");
                return;
            }
            String boundary = new String(rawBody, 0, firstCrlf, StandardCharsets.UTF_8);

            // Find start of file content
            int doubleCrlf = findSequence(rawBody, new byte[]{13, 10, 13, 10}, 0);
            if (doubleCrlf == -1) {
                sendResponse(exchange, 400, "Malformed headers");
                return;
            }
            int dataStart = doubleCrlf + 4;

            // Parse headers to get filename
            String headers = new String(rawBody, firstCrlf + 2, doubleCrlf - (firstCrlf + 2), StandardCharsets.UTF_8);
            String filename = "uploaded_file";
            Pattern pattern = Pattern.compile("filename=\"([^\"]+)\"");
            Matcher matcher = pattern.matcher(headers);
            if (matcher.find()) {
                filename = sanitizeFilename(matcher.group(1));
            }

            // Override with relative folder path if passed via query parameter
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null) {
                for (String param : query.split("&")) {
                    String[] pair = param.split("=");
                    if (pair.length > 1 && "path".equals(pair[0])) {
                        String rawPath = java.net.URLDecoder.decode(pair[1], StandardCharsets.UTF_8.toString());
                        String cleanPath = sanitizeRelativePath(rawPath);
                        if (!cleanPath.isEmpty()) {
                            filename = cleanPath;
                        }
                    }
                }
            }

            // Find end of file content (starts with \r\n + boundary)
            byte[] boundaryIndicator = ("\r\n" + boundary).getBytes(StandardCharsets.UTF_8);
            int dataEnd = findSequence(rawBody, boundaryIndicator, dataStart);
            if (dataEnd == -1) {
                sendResponse(exchange, 400, "Boundary mismatch at end");
                return;
            }

            // Extract file bytes
            byte[] fileData = Arrays.copyOfRange(rawBody, dataStart, dataEnd);

            System.out.println("Uploading file: " + filename + " (" + fileData.length + " bytes)");

            // Perform secure chunking and distribution
            int totalChunks = (int) Math.ceil((double) fileData.length / CHUNK_SIZE);
            if (totalChunks == 0) {
                totalChunks = 1;
                fileData = new byte[0];
            }

            for (int i = 0; i < totalChunks; i++) {
                int start = i * CHUNK_SIZE;
                int end = Math.min(start + CHUNK_SIZE, fileData.length);
                byte[] chunkBytes = Arrays.copyOfRange(fileData, start, end);

                String chunkHash = calculateSHA256(chunkBytes);

                // 1. Allocate from Master
                String masterResponse = sendMasterCommand("ALLOCATE_CHUNK " + filename + " " + i + " " + chunkHash);
                if (masterResponse == null || !masterResponse.startsWith("SUCCESS")) {
                    throw new IOException("Failed to allocate chunks from Master: " + masterResponse);
                }

                // Parse allocation response: SUCCESS <chunkName> <port1,port2>
                String[] allocTokens = masterResponse.split(" ");
                String assignedChunkName = allocTokens[1];
                String[] assignedPorts = allocTokens[2].split(",");

                // 2. Stream to all allocated DataNodes
                for (String portStr : assignedPorts) {
                    int dnPort = Integer.parseInt(portStr);
                    String dnResponse = writeChunkToDataNode(dnPort, assignedChunkName, chunkBytes, chunkHash);
                    if (!"SUCCESS".equals(dnResponse)) {
                        throw new IOException("Failed to write to DataNode " + dnPort + ": " + dnResponse);
                    }
                }
            }

            sendResponse(exchange, 200, "File uploaded and distributed successfully!");

        } catch (Exception e) {
            e.printStackTrace();
            sendResponse(exchange, 500, "Server Error: " + e.getMessage());
        }
    }

    private String writeChunkToDataNode(int port, String chunkName, byte[] data, String sha256) {
        try (Socket socket = new Socket("localhost", port);
             DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
             DataInputStream dis = new DataInputStream(socket.getInputStream())) {

            dos.writeUTF("WRITE_CHUNK " + chunkName + " " + data.length + " " + sha256);
            dos.write(data);
            dos.flush();

            return dis.readUTF();
        } catch (IOException e) {
            return "ERROR " + e.getMessage();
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

    private int findSequence(byte[] data, byte[] sequence, int start) {
        for (int i = start; i < data.length - sequence.length + 1; i++) {
            boolean match = true;
            for (int j = 0; j < sequence.length; j++) {
                if (data[i + j] != sequence[j]) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }

    private String sanitizeFilename(String filename) {
        String base = new File(filename).getName();
        return base.replaceAll("[^a-zA-Z0-9_\\-\\.]", "");
    }

    private String sanitizeRelativePath(String path) {
        path = path.replace('\\', '/');
        String[] segments = path.split("/");
        java.util.List<String> safeSegments = new java.util.ArrayList<>();
        for (String segment : segments) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                continue;
            }
            String clean = segment.replaceAll("[^a-zA-Z0-9_\\-\\.]", "");
            if (!clean.isEmpty()) {
                safeSegments.add(clean);
            }
        }
        return String.join("/", safeSegments);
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
