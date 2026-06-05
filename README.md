# Secure Distributed File Storage System

A high-performance, secure, and fault-tolerant **Distributed File Storage System** modeled on the architecture principles of Google File System (GFS) and Hadoop Distributed File System (HDFS). 

This project splits, distributes, replicates, and verifies files across a multi-node cluster, monitored by a central metadata manager and rendered inside a premium glassmorphic dark-mode web console.

---

## 🌟 Key Features

* **Control & Data Plane Decoupling**: Clients query the Metadata Master for coordinates but stream file data blocks directly to/from storage nodes (DataNodes) to prevent central bandwidth bottlenecks.
* **File Chunking & Splitting**: Automatically partitions large uploads into fixed-size binary blocks (default `1MB` chunks) for optimized storage and parallel processing.
* **High Availability & Replication**: Every file block is written to multiple storage nodes (Default replication factor = 2).
* **SHA-256 Cryptographic Data Integrity**: DataNodes verify local SHA-256 block signatures before serving files, safeguarding the cluster against **bitrot (disk decay)** and **tampering**.
* **Automatic Failover & Healing**: If a DataNode is offline or serves a corrupted block (tampered signature), the gateway automatically requests the block replica from a backup node.
* **Modern Web Console Console**: A premium dark-mode, glassmorphic UI showcasing live cluster topology (Online/Offline statuses, active ports) and an interactive File Vault.
* **Folder & Multi-File Upload**: Supports drag-and-drop of multiple files or complete folder directory structures, preserving relative folder paths.

---

## ⚙️ System Architecture

```mermaid
graph TD
    Client[React/JS Web Console] -->|1. Get Block Allocations| Master[Metadata Master Node :9000]
    Master -->|Heartbeat & Block Registry| DN1[DataNode 1 :10001]
    Master -->|Heartbeat & Block Registry| DN2[DataNode 2 :10002]
    Master -->|Heartbeat & Block Registry| DN3[DataNode 3 :10003]
    
    Client -->|2. Stream Chunk 1| DN1
    DN1 -->|3. Replicate Chunk 1| DN2
    
    subgraph Storage Cluster
        DN1
        DN2
        DN3
    end

    subgraph Controller & Registry
        Master
        DB[(metadata.dat State Db)]
        Master --- DB
    end
```

---

## 📂 Project Structure

```text
├── master/
│   └── MasterServer.java       # Central Controller, handles registry, heartbeats & allocations
├── datanode/
│   └── DataNodeServer.java     # Lightweight storage daemon listening to chunk read/write commands
├── backend/
│   ├── server/
│   │   └── APIServer.java      # API Gateway entrypoint mapping context routes
│   └── api/
│       ├── UploadHandler.java  # Parses multipart uploads, handles chunking & distribution
│       ├── DownloadHandler.java# Sequentially retrieves chunks with SHA-256 validation & failover
│       ├── StatusHandler.java  # Exposes cluster topology nodes & file registry JSON
│       └── DeleteHandler.java  # Wipes chunks from DataNodes and removes metadata records
├── frontend/
│   ├── index.html              # Dark glassmorphic Dashboard UI
│   └── app.js                  # AJAX Controller, drag-and-drop & polling routines
├── run_cluster.ps1             # PowerShell script to compile and run the cluster
└── .gitignore                  # Prevents committing compiled classes & local blocks storage
```

---

## 🚀 How to Run the Project

### Prerequisites
* Java JDK (Version 8 or higher) installed and added to your system `PATH`.
* PowerShell (On Windows) or Git Bash.

### Step 1: Clone the Repository
```bash
git clone https://github.com/<your-username>/<your-repo-name>.git
cd distributed-file-storage-system
```

### Step 2: Run the Startup Script
Open a PowerShell terminal inside the project folder and execute the helper script:
```powershell
powershell -ExecutionPolicy Bypass -File .\run_cluster.ps1
```
*This script will compile all Java source files and launch the **Master Server**, **API Gateway**, and **3 distinct DataNodes** in separate process console windows.*

### Step 3: Open the Web Dashboard
Double-click or open **`frontend/index.html`** in any web browser. You will see the active nodes map and upload drop-zone ready to secure files or folders.

---

## 🔒 Security & Verification Tests

To verify the cluster's security features:
1. **Security Integrity (Tamper Test)**: Upload a file. Manually open a DataNode folder (e.g. `storage/datanode_10002/`) and edit one of the `.txt` part files using a text editor. Attempt to download the file from the Web Console; the gateway will catch the `Integrity mismatch`, bypass the corrupt node, and download a healthy replica from Node 3 instead!
2. **Path Traversal Protection**: Upload files using traversal characters (`../../secret.txt`). The system sanitizes the file path, keeping uploads sandboxed inside the designated cluster storage boundaries.
