# Compile all files
Write-Host "Compiling Java Files..."
javac master/MasterServer.java backend/server/APIServer.java backend/api/*.java datanode/DataNodeServer.java

if ($LASTEXITCODE -eq 0) {
    Write-Host "Compilation Success. Launching Cluster..."
    
    # Start Master
    Start-Process java -ArgumentList "master.MasterServer"
    Start-Sleep -Seconds 1
    
    # Start API Server
    Start-Process java -ArgumentList "backend.server.APIServer"
    Start-Sleep -Seconds 1
    
    # Start DataNodes
    Start-Process java -ArgumentList "datanode.DataNodeServer 10001 storage/datanode_10001"
    Start-Process java -ArgumentList "datanode.DataNodeServer 10002 storage/datanode_10002"
    Start-Process java -ArgumentList "datanode.DataNodeServer 10003 storage/datanode_10003"
    
    Write-Host "Cluster started successfully!"
    Write-Host "DataNodes running on ports 10001, 10002, 10003"
    Write-Host "Open frontend/index.html in your browser."
} else {
    Write-Host "Compilation Failed."
}
