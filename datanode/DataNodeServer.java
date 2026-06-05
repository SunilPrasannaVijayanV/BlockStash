package datanode;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public class DataNodeServer {

    private final int port;
    private final File storageDir;
    private final String masterHost = "localhost";
    private final int masterPort = 9000;

    public DataNodeServer(int port, String storagePath) {
        this.port = port;
        this.storageDir = new File(storagePath);
        if (!this.storageDir.exists()) {
            this.storageDir.mkdirs();
        }
    }

    public void start() {
        System.out.println("DataNode running on port " + port + ", storage: " + storageDir.getAbsolutePath());

        // Register and start Heartbeat thread
        startHeartbeatSender();

        // Start listening for TCP commands (Reads / Writes)
        try (ServerSocket serverSocket = new ServerSocket(port)) {
            while (true) {
                Socket clientSocket = serverSocket.accept();
                // Handle client request in a new thread
                new Thread(() -> handleConnection(clientSocket)).start();
            }
        } catch (IOException e) {
            System.err.println("DataNode Server Error on port " + port + ": " + e.getMessage());
        }
    }

    private void startHeartbeatSender() {
        Thread heartbeatThread = new Thread(() -> {
            while (true) {
                try {
                    // Try to register / send heartbeat
                    sendMasterCommand("HEARTBEAT " + port);
                } catch (Exception e) {
                    // Silent retry, master might be offline briefly
                }
                try {
                    Thread.sleep(5000); // Send heartbeat every 5 seconds
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        heartbeatThread.setDaemon(true);
        heartbeatThread.start();
    }

    private void sendMasterCommand(String cmd) throws IOException {
        try (Socket socket = new Socket(masterHost, masterPort);
             PrintWriter out = new PrintWriter(socket.getOutputStream(), true)) {
            out.println(cmd);
        }
    }

    private void handleConnection(Socket socket) {
        try (
            DataInputStream dis = new DataInputStream(socket.getInputStream());
            DataOutputStream dos = new DataOutputStream(socket.getOutputStream())
        ) {
            String requestLine = dis.readUTF();
            String[] tokens = requestLine.split(" ");
            String command = tokens[0];

            if ("WRITE_CHUNK".equals(command)) {
                // Command format: WRITE_CHUNK <chunk_name> <size> <expected_sha256>
                String chunkName = sanitizeFilename(tokens[1]);
                int size = Integer.parseInt(tokens[2]);
                String expectedHash = tokens[3];

                byte[] data = new byte[size];
                dis.readFully(data);

                // Verify SHA-256 integrity
                String actualHash = calculateSHA256(data);
                if (!actualHash.equalsIgnoreCase(expectedHash)) {
                    dos.writeUTF("ERROR Hash mismatch");
                    dos.flush();
                    System.err.println("Write Chunk " + chunkName + " failed: SHA-256 mismatch");
                    return;
                }

                // Secure Write to local disk
                File chunkFile = new File(storageDir, chunkName);
                File hashFile = new File(storageDir, chunkName + ".sha256");

                try (FileOutputStream fos = new FileOutputStream(chunkFile)) {
                    fos.write(data);
                }

                try (PrintWriter pw = new PrintWriter(hashFile)) {
                    pw.print(actualHash);
                }

                dos.writeUTF("SUCCESS");
                dos.flush();
                System.out.println("Stored chunk: " + chunkName + " (" + size + " bytes)");

            } else if ("READ_CHUNK".equals(command)) {
                // Command format: READ_CHUNK <chunk_name>
                String chunkName = sanitizeFilename(tokens[1]);
                File chunkFile = new File(storageDir, chunkName);
                File hashFile = new File(storageDir, chunkName + ".sha256");

                if (!chunkFile.exists() || !hashFile.exists()) {
                    dos.writeUTF("ERROR Not found");
                    dos.flush();
                    return;
                }

                // Read bytes
                byte[] data = Files.readAllBytes(chunkFile.toPath());
                String savedHash = new String(Files.readAllBytes(hashFile.toPath())).trim();

                // Check integrity before sending
                String currentHash = calculateSHA256(data);
                if (!currentHash.equalsIgnoreCase(savedHash)) {
                    dos.writeUTF("ERROR Integrity mismatch");
                    dos.flush();
                    System.err.println("Read Chunk " + chunkName + " aborted: Local file tampered!");
                    return;
                }

                dos.writeUTF("SUCCESS " + data.length);
                dos.write(data);
                dos.flush();
                System.out.println("Served chunk: " + chunkName);

            } else if ("DELETE_CHUNK".equals(command)) {
                // Command format: DELETE_CHUNK <chunk_name>
                String chunkName = sanitizeFilename(tokens[1]);
                File chunkFile = new File(storageDir, chunkName);
                File hashFile = new File(storageDir, chunkName + ".sha256");

                boolean deleted = true;
                if (chunkFile.exists()) {
                    deleted = chunkFile.delete();
                }
                if (hashFile.exists()) {
                    deleted = deleted && hashFile.delete();
                }

                if (deleted) {
                    dos.writeUTF("SUCCESS");
                } else {
                    dos.writeUTF("ERROR Failed to delete");
                }
                dos.flush();
                System.out.println("Deleted chunk: " + chunkName);

            } else {
                dos.writeUTF("ERROR Unknown command");
                dos.flush();
            }

        } catch (Exception e) {
            System.err.println("Error handling connection in DataNode " + port + ": " + e.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                // Ignore
            }
        }
    }

    private String sanitizeFilename(String name) {
        // Strip out any path traversal elements to stay inside storage directory
        String base = Paths.get(name).getFileName().toString();
        // Remove characters that might be dangerous
        return base.replaceAll("[^a-zA-Z0-9_\\-\\.]", "");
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

    public static void main(String[] args) {
        int port = 10001;
        String storagePath = "storage/datanode_10001";

        if (args.length >= 2) {
            port = Integer.parseInt(args[0]);
            storagePath = args[1];
        }

        DataNodeServer node = new DataNodeServer(port, storagePath);
        node.start();
    }
}
