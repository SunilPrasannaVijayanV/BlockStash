package backend.server;

import com.sun.net.httpserver.HttpServer;
import backend.api.UploadHandler;
import backend.api.DownloadHandler;
import backend.api.StatusHandler;
import backend.api.DeleteHandler;

import java.net.InetSocketAddress;

public class APIServer {

    public static void main(String[] args) throws Exception {

        HttpServer server = HttpServer.create(
                new InetSocketAddress(8080), 0);

        server.createContext("/upload", new UploadHandler());
        server.createContext("/download", new DownloadHandler());
        server.createContext("/status", new StatusHandler());
        server.createContext("/delete", new DeleteHandler());

        server.setExecutor(null);
        server.start();

        System.out.println("API Server running at http://localhost:8080");
    }
}
