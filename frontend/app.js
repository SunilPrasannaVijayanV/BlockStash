const API_URL = "http://localhost:8080";

// Run initial status scan and start loop
document.addEventListener("DOMContentLoaded", () => {
    fetchClusterStatus();
    setInterval(fetchClusterStatus, 3000); // Poll every 3 seconds
});

function fetchClusterStatus() {
    fetch(`${API_URL}/status`)
        .then(response => {
            if (!response.ok) throw new Error("Gateway offline");
            return response.json();
        })
        .then(data => {
            updateGatewayStatus(true);
            updateDataNodes(data.activeNodes);
            updateFilesList(data.files);
        })
        .catch(error => {
            console.error("Cluster connection error:", error);
            updateGatewayStatus(false);
            // Mark all storage nodes offline if gateway is down
            updateDataNodes([]);
        });
}

function updateGatewayStatus(isOnline) {
    const statusText = document.getElementById("gateway-status");
    const statusDot = document.querySelector(".status-dot");
    
    if (isOnline) {
        statusText.innerText = "Gateway Server Active";
        statusText.parentElement.style.color = "var(--accent-success)";
        statusText.parentElement.style.borderColor = "rgba(16, 185, 129, 0.2)";
        statusText.parentElement.style.background = "rgba(16, 185, 129, 0.1)";
        statusDot.style.backgroundColor = "var(--accent-success)";
    } else {
        statusText.innerText = "Gateway Server Offline";
        statusText.parentElement.style.color = "var(--accent-danger)";
        statusText.parentElement.style.borderColor = "rgba(244, 63, 94, 0.2)";
        statusText.parentElement.style.background = "rgba(244, 63, 94, 0.1)";
        statusDot.style.backgroundColor = "var(--accent-danger)";
    }
}

function updateDataNodes(activeNodes) {
    const targetPorts = [10001, 10002, 10003];

    targetPorts.forEach(port => {
        const ind = document.getElementById(`dn-${port}-ind`);
        const txt = document.getElementById(`dn-${port}-text`);
        const card = document.getElementById(`dn-${port}`);

        if (activeNodes.includes(port) || activeNodes.includes(String(port))) {
            ind.className = "status-indicator status-online";
            txt.innerText = "Active";
            txt.style.color = "var(--accent-success)";
            card.style.opacity = "1";
        } else {
            ind.className = "status-indicator status-offline";
            txt.innerText = "Offline";
            txt.style.color = "var(--accent-danger)";
            card.style.opacity = "0.7";
        }
    });
}

function updateFilesList(files) {
    const filesTable = document.getElementById("filesTable");
    const filesList = document.getElementById("filesList");
    const noFiles = document.getElementById("noFiles");

    if (!files || files.length === 0) {
        filesTable.style.display = "none";
        noFiles.style.display = "block";
        return;
    }

    noFiles.style.display = "none";
    filesTable.style.display = "table";
    filesList.innerHTML = "";

    files.forEach(fileName => {
        const tr = document.createElement("tr");

        const nameCell = document.createElement("td");
        nameCell.innerText = fileName;
        nameCell.style.fontWeight = "500";
        tr.appendChild(nameCell);

        const actionsCell = document.createElement("td");
        actionsCell.className = "actions-cell";

        // Download Button
        const dlBtn = document.createElement("a");
        dlBtn.href = `${API_URL}/download?file=${encodeURIComponent(fileName)}`;
        dlBtn.className = "btn btn-download";
        dlBtn.innerHTML = `<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg> Download`;
        actionsCell.appendChild(dlBtn);

        // Delete Button
        const delBtn = document.createElement("button");
        delBtn.className = "btn btn-delete";
        delBtn.innerHTML = `<svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/><line x1="10" y1="11" x2="10" y2="17"/><line x1="14" y1="11" x2="14" y2="17"/></svg> Delete`;
        delBtn.onclick = () => deleteFile(fileName);
        actionsCell.appendChild(delBtn);

        tr.appendChild(actionsCell);
        filesList.appendChild(tr);
    });
}

function uploadFileList(files, relativePathsMap = null) {
    const status = document.getElementById("status");
    const progressContainer = document.getElementById("progressContainer");
    const progressBar = document.getElementById("progressBar");

    let uploadedCount = 0;
    const totalFiles = files.length;

    progressContainer.style.display = "block";
    progressBar.style.width = "0%";
    status.innerText = `Preparing to distribute ${totalFiles} file(s)...`;
    status.style.color = "var(--text-muted)";

    function uploadNext() {
        if (uploadedCount >= totalFiles) {
            progressBar.style.width = "100%";
            status.innerText = `Successfully secured ${totalFiles} file(s) in the cluster!`;
            status.style.color = "var(--accent-success)";
            
            // Clear inputs
            document.getElementById("fileInput").value = "";
            document.getElementById("folderInput").value = "";
            
            fetchClusterStatus(); // Reload files
            setTimeout(() => {
                progressContainer.style.display = "none";
                progressBar.style.width = "0%";
            }, 3000);
            return;
        }

        const file = files[uploadedCount];
        const path = (relativePathsMap && relativePathsMap.get(file)) || file.name;
        
        status.innerText = `Distributing [${uploadedCount + 1}/${totalFiles}]: ${path}...`;
        progressBar.style.width = `${Math.round((uploadedCount / totalFiles) * 100)}%`;

        const formData = new FormData();
        formData.append("file", file);

        const uploadUrl = path !== file.name 
            ? `${API_URL}/upload?path=${encodeURIComponent(path)}`
            : `${API_URL}/upload`;

        fetch(uploadUrl, {
            method: "POST",
            body: formData
        })
        .then(response => {
            if (!response.ok) throw new Error("Upload failed");
            uploadedCount++;
            uploadNext();
        })
        .catch(error => {
            progressBar.style.width = "100%";
            progressBar.style.background = "var(--accent-danger)";
            status.innerText = `Error distributing: ${path}`;
            status.style.color = "var(--accent-danger)";
            console.error(error);

            setTimeout(() => {
                progressContainer.style.display = "none";
                progressBar.style.width = "0%";
                progressBar.style.background = "linear-gradient(90deg, var(--accent-primary) 0%, var(--accent-secondary) 100%)";
            }, 3000);
        });
    }

    uploadNext();
}

function uploadSelectedFile() {
    const fileInput = document.getElementById("fileInput");
    if (fileInput.files.length === 0) return;
    uploadFileList(Array.from(fileInput.files));
}

function uploadSelectedFolder() {
    const folderInput = document.getElementById("folderInput");
    if (folderInput.files.length === 0) return;
    const files = Array.from(folderInput.files);
    const pathsMap = new Map();
    files.forEach(f => {
        pathsMap.set(f, f.webkitRelativePath || f.name);
    });
    uploadFileList(files, pathsMap);
}

function deleteFile(fileName) {
    if (!confirm(`Are you sure you want to remove "${fileName}" from the cluster?`)) {
        return;
    }

    fetch(`${API_URL}/delete?file=${encodeURIComponent(fileName)}`)
        .then(response => {
            if (!response.ok) throw new Error("Deletion failed");
            fetchClusterStatus();
        })
        .catch(error => {
            alert("Error deleting file: " + error.message);
        });
}

// Add Drag & Drop Support to upload-zone
const uploadZone = document.querySelector(".upload-zone");
if (uploadZone) {
    ['dragenter', 'dragover'].forEach(eventName => {
        uploadZone.addEventListener(eventName, (e) => {
            e.preventDefault();
            uploadZone.style.borderColor = "var(--accent-primary)";
            uploadZone.style.background = "rgba(99, 102, 241, 0.04)";
        }, false);
    });

    ['dragleave', 'drop'].forEach(eventName => {
        uploadZone.addEventListener(eventName, (e) => {
            e.preventDefault();
            uploadZone.style.borderColor = "rgba(255, 255, 255, 0.1)";
            uploadZone.style.background = "rgba(255, 255, 255, 0.01)";
        }, false);
    });

    uploadZone.addEventListener('drop', (e) => {
        const dt = e.dataTransfer;
        const files = Array.from(dt.files);
        if (files.length > 0) {
            uploadFileList(files);
        }
    }, false);
}
