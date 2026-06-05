package master;

import java.io.*;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.*;
import java.util.concurrent.*;
import java.nio.file.Paths;

public class MasterServer {

    private static final int PORT = 9000;
    private static final String METADATA_FILE = "metadata.dat";

    // Metadata Tables
    // Maps filename -> list of chunk names
    private static final Map<String, List<String>> fileTable = new ConcurrentHashMap<>();
    // Maps chunk name -> list of DataNode ports storing it
    private static final Map<String, List<Integer>> chunkReplicaMap = new ConcurrentHashMap<>();
    // Maps chunk name -> SHA-256 hash
    private static final Map<String, String> chunkHashMap = new ConcurrentHashMap<>();

    // Active DataNode membership: maps port -> last heartbeat timestamp
    private static final Map<Integer, Long> activeNodes = new ConcurrentHashMap<>();

    // Replication Factor
    private static final int REPLICATION_FACTOR = 2;

    public static void main(String[] args) throws Exception {
        loadMetadata();

        // Start Node Health Checker daemon
        startHealthChecker();

        ServerSocket serverSocket = new ServerSocket(PORT);
        System.out.println("Secure Master Server running on port " + PORT);

        ExecutorService pool = Executors.newCachedThreadPool();

        while (true) {
            Socket socket = serverSocket.accept();
            pool.execute(() -> handleConnection(socket));
        }
    }

    private static void startHealthChecker() {
        Thread checker = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(3000); // Check every 3 seconds
                    long now = System.currentTimeMillis();
                    List<Integer> deadNodes = new ArrayList<>();

                    for (Map.Entry<Integer, Long> entry : activeNodes.entrySet()) {
                        if (now - entry.getValue() > 10000) { // 10 seconds timeout
                            deadNodes.add(entry.getKey());
                        }
                    }

                    for (Integer port : deadNodes) {
                        activeNodes.remove(port);
                        System.out.println("DataNode on port " + port + " marked OFFLINE (missed heartbeats)");
                    }
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        checker.setDaemon(true);
        checker.start();
    }

    private static void handleConnection(Socket socket) {
        try (
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            PrintWriter out = new PrintWriter(socket.getOutputStream(), true)
        ) {
            String request = in.readLine();
            if (request == null) return;

            String[] tokens = request.split(" ");
            String command = tokens[0];

            switch (command) {
                case "HEARTBEAT":
                case "REGISTER":
                    // Format: HEARTBEAT <port>
                    int nodePort = Integer.parseInt(tokens[1]);
                    if (!activeNodes.containsKey(nodePort)) {
                        System.out.println("DataNode on port " + nodePort + " registered successfully.");
                    }
                    activeNodes.put(nodePort, System.currentTimeMillis());
                    out.println("SUCCESS");
                    break;

                case "GET_ACTIVE_NODES":
                    // Format: GET_ACTIVE_NODES
                    List<String> portsStr = new ArrayList<>();
                    for (int p : activeNodes.keySet()) {
                        portsStr.add(String.valueOf(p));
                    }
                    out.println("SUCCESS " + String.join(",", portsStr));
                    break;

                case "ALLOCATE_CHUNK":
                    // Format: ALLOCATE_CHUNK <filename> <chunk_index> <sha256>
                    String filename = sanitizeFilename(tokens[1]);
                    int chunkIndex = Integer.parseInt(tokens[2]);
                    String sha256 = tokens[3];

                    // Select replication nodes
                    List<Integer> selectedNodes = selectNodesForUpload();
                    if (selectedNodes.isEmpty()) {
                        out.println("ERROR No active storage nodes available");
                        break;
                    }

                    String chunkName = filename.replace('/', '_') + "_part_" + chunkIndex;
                    chunkReplicaMap.put(chunkName, selectedNodes);
                    chunkHashMap.put(chunkName, sha256);

                    // Add to fileTable
                    fileTable.computeIfAbsent(filename, k -> Collections.synchronizedList(new ArrayList<>()));
                    List<String> chunks = fileTable.get(filename);
                    if (!chunks.contains(chunkName)) {
                        chunks.add(chunkName);
                    }

                    // Save state
                    saveMetadata();

                    // Return selected nodes ports list
                    List<String> selectedPortsStr = new ArrayList<>();
                    for (int p : selectedNodes) {
                        selectedPortsStr.add(String.valueOf(p));
                    }
                    out.println("SUCCESS " + chunkName + " " + String.join(",", selectedPortsStr));
                    break;

                case "GET_FILE_METADATA":
                    // Format: GET_FILE_METADATA <filename>
                    String fileToGet = sanitizeFilename(tokens[1]);
                    if (!fileTable.containsKey(fileToGet)) {
                        out.println("ERROR File not found");
                        break;
                    }

                    List<String> fileChunks = fileTable.get(fileToGet);
                    StringBuilder metaResponse = new StringBuilder("SUCCESS ");
                    for (int i = 0; i < fileChunks.size(); i++) {
                        String chk = fileChunks.get(i);
                        String hash = chunkHashMap.get(chk);
                        List<Integer> nodes = chunkReplicaMap.get(chk);

                        List<String> nodePorts = new ArrayList<>();
                        if (nodes != null) {
                            for (int n : nodes) {
                                nodePorts.add(String.valueOf(n));
                            }
                        }

                        metaResponse.append(chk).append(":")
                                    .append(hash).append(":")
                                    .append(String.join(",", nodePorts));

                        if (i < fileChunks.size() - 1) {
                            metaResponse.append(";");
                        }
                    }
                    out.println(metaResponse.toString());
                    break;

                case "GET_FILES_LIST":
                    // Format: GET_FILES_LIST
                    if (fileTable.isEmpty()) {
                        out.println("SUCCESS ");
                    } else {
                        out.println("SUCCESS " + String.join(",", fileTable.keySet()));
                    }
                    break;

                case "DELETE_FILE":
                    // Format: DELETE_FILE <filename>
                    String fileToDelete = sanitizeFilename(tokens[1]);
                    if (!fileTable.containsKey(fileToDelete)) {
                        out.println("ERROR File not found");
                        break;
                    }

                    List<String> chunksToDelete = fileTable.remove(fileToDelete);
                    StringBuilder deleteMeta = new StringBuilder("SUCCESS ");
                    for (int i = 0; i < chunksToDelete.size(); i++) {
                        String chk = chunksToDelete.get(i);
                        List<Integer> nodes = chunkReplicaMap.remove(chk);
                        chunkHashMap.remove(chk);

                        List<String> nodePorts = new ArrayList<>();
                        if (nodes != null) {
                            for (int n : nodes) {
                                nodePorts.add(String.valueOf(n));
                            }
                        }

                        deleteMeta.append(chk).append(":").append(String.join(",", nodePorts));
                        if (i < chunksToDelete.size() - 1) {
                            deleteMeta.append(";");
                        }
                    }

                    // Save state
                    saveMetadata();

                    out.println(deleteMeta.toString());
                    break;

                default:
                    out.println("ERROR Unknown command");
            }
        } catch (Exception e) {
            System.err.println("Error handling connection: " + e.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException e) {
                // Ignore
            }
        }
    }

    private static List<Integer> selectNodesForUpload() {
        List<Integer> active = new ArrayList<>(activeNodes.keySet());
        if (active.isEmpty()) {
            return Collections.emptyList();
        }

        // Shuffle to distribute load across random nodes
        Collections.shuffle(active);

        List<Integer> selected = new ArrayList<>();
        int limit = Math.min(REPLICATION_FACTOR, active.size());
        for (int i = 0; i < limit; i++) {
            selected.add(active.get(i));
        }
        return selected;
    }

    private static String sanitizeFilename(String filename) {
        filename = filename.replace('\\', '/');
        String[] parts = filename.split("/");
        List<String> cleanParts = new ArrayList<>();
        for (String p : parts) {
            if (p.isEmpty() || ".".equals(p) || "..".equals(p)) continue;
            String clean = p.replaceAll("[^a-zA-Z0-9_\\-\\.]", "");
            if (!clean.isEmpty()) cleanParts.add(clean);
        }
        return String.join("/", cleanParts);
    }

    private static synchronized void saveMetadata() {
        File file = new File(METADATA_FILE);
        try (PrintWriter pw = new PrintWriter(new FileOutputStream(file))) {
            // Write files
            for (Map.Entry<String, List<String>> entry : fileTable.entrySet()) {
                pw.println("FILE " + entry.getKey() + " " + String.join(",", entry.getValue()));
            }
            // Write chunks
            for (Map.Entry<String, List<Integer>> entry : chunkReplicaMap.entrySet()) {
                String chkName = entry.getKey();
                String hash = chunkHashMap.get(chkName);
                List<String> ports = new ArrayList<>();
                for (int port : entry.getValue()) {
                    ports.add(String.valueOf(port));
                }
                pw.println("CHUNK " + chkName + " " + hash + " " + String.join(",", ports));
            }
            pw.flush();
        } catch (IOException e) {
            System.err.println("Failed to save metadata: " + e.getMessage());
        }
    }

    private static synchronized void loadMetadata() {
        File file = new File(METADATA_FILE);
        if (!file.exists()) return;

        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] tokens = line.split(" ");
                if (tokens.length < 3) continue;

                String type = tokens[0];
                if ("FILE".equals(type)) {
                    String filename = tokens[1];
                    String[] chunkList = tokens[2].split(",");
                    List<String> list = Collections.synchronizedList(new ArrayList<>(Arrays.asList(chunkList)));
                    fileTable.put(filename, list);
                } else if ("CHUNK".equals(type)) {
                    String chunkName = tokens[1];
                    String hash = tokens[2];
                    String[] portList = tokens[3].split(",");
                    List<Integer> list = new CopyOnWriteArrayList<>();
                    for (String p : portList) {
                        list.add(Integer.parseInt(p));
                    }
                    chunkReplicaMap.put(chunkName, list);
                    chunkHashMap.put(chunkName, hash);
                }
            }
            System.out.println("Metadata loaded successfully. " + fileTable.size() + " files index recovered.");
        } catch (Exception e) {
            System.err.println("Error loading metadata: " + e.getMessage());
        }
    }
}
