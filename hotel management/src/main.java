// src/Main.java
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.text.*;

public class Main {
    static final int PORT = 8000;
    static final File DATA_FILE = new File("data/store.ser");

    public static void main(String[] args) throws Exception {
        DataStore store = DataStore.load();

        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/", new StaticHandler("web"));
        server.createContext("/api/rooms", new RoomsHandler(store));
        server.createContext("/api/bookings", new BookingsHandler(store));
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        System.out.println("Server started at http://localhost:" + PORT + "/index.html");
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { store.save(); } catch (Exception e) { e.printStackTrace(); }
        }));
    }

    // ---------- Handlers ----------
    static class StaticHandler implements HttpHandler {
        private final Path base;
        StaticHandler(String baseDir) { base = Paths.get(baseDir).toAbsolutePath(); }
        @Override public void handle(HttpExchange ex) throws IOException {
            URI uri = ex.getRequestURI();
            String path = uri.getPath();
            if (path.equals("/")) path = "/index.html";
            Path file = base.resolve(path.substring(1)).normalize();
            if (!file.startsWith(base) || !Files.exists(file)) {
                byte[] msg = "404 Not Found".getBytes();
                ex.sendResponseHeaders(404, msg.length);
                ex.getResponseBody().write(msg);
                ex.close();
                return;
            }
            String ct = guessContentType(file.toString());
            ex.getResponseHeaders().set("Content-Type", ct);
            byte[] bytes = Files.readAllBytes(file);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        }
        private String guessContentType(String name){
            if (name.endsWith(".html")) return "text/html; charset=utf-8";
            if (name.endsWith(".css")) return "text/css; charset=utf-8";
            if (name.endsWith(".js")) return "application/javascript; charset=utf-8";
            if (name.endsWith(".json")) return "application/json; charset=utf-8";
            return "application/octet-stream";
        }
    }

    static Map<String,String> parseForm(InputStream is) throws IOException {
        String body = new String(is.readAllBytes(), "UTF-8");
        Map<String,String> map = new HashMap<>();
        for (String kv : body.split("&")) {
            if (kv.isEmpty()) continue;
            String[] parts = kv.split("=",2);
            String k = URLDecoder.decode(parts[0], "UTF-8");
            String v = parts.length>1 ? URLDecoder.decode(parts[1], "UTF-8") : "";
            map.put(k, v);
        }
        return map;
    }

    static void sendJson(HttpExchange ex, int code, String json) throws IOException {
        byte[] b = json.getBytes("UTF-8");
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    // ---------- Room handlers ----------
    static class RoomsHandler implements HttpHandler {
        DataStore store;
        RoomsHandler(DataStore s){ store=s; }
        @Override public void handle(HttpExchange ex) throws IOException {
            String method = ex.getRequestMethod();
            if (method.equalsIgnoreCase("GET")) {
                StringBuilder sb = new StringBuilder();
                sb.append("[");
                boolean first=true;
                for (Room r : store.rooms) {
                    if(!first) sb.append(",");
                    sb.append(r.toJson());
                    first=false;
                }
                sb.append("]");
                sendJson(ex,200,sb.toString());
            } else if (method.equalsIgnoreCase("POST")) {
                Map<String,String> form = parseForm(ex.getRequestBody());
                String number = form.getOrDefault("number","");
                String type = form.getOrDefault("type","");
                String priceS = form.getOrDefault("price","0");
                double price = 0;
                try { price = Double.parseDouble(priceS); } catch(Exception ignored){}
                Room r = new Room(number,type,price);
                store.rooms.add(r);
                store.save();
                sendJson(ex,201,r.toJson());
            } else {
                ex.sendResponseHeaders(405,-1);
                ex.close();
            }
        }
    }

    // ---------- Booking handlers ----------
    static class BookingsHandler implements HttpHandler {
        DataStore store;
        BookingsHandler(DataStore s){ store=s; }
        @Override public void handle(HttpExchange ex) throws IOException {
            String method = ex.getRequestMethod();
            if (method.equalsIgnoreCase("GET")) {
                StringBuilder sb = new StringBuilder();
                sb.append("[");
                boolean first=true;
                for (Booking b : store.bookings) {
                    if(!first) sb.append(",");
                    sb.append(b.toJson());
                    first=false;
                }
                sb.append("]");
                sendJson(ex,200,sb.toString());
            } else if (method.equalsIgnoreCase("POST")) {
                Map<String,String> form = parseForm(ex.getRequestBody());
                String customer = form.getOrDefault("customer","");
                String roomNumber = form.getOrDefault("roomNumber","");
                String from = form.getOrDefault("fromDate","");
                String to = form.getOrDefault("toDate","");
                Booking b = new Booking(customer, roomNumber, from, to);
                store.bookings.add(b);
                store.save();
                sendJson(ex,201,b.toJson());
            } else {
                ex.sendResponseHeaders(405,-1);
                ex.close();
            }
        }
    }

    // ---------- Data models and store ----------
    static class Room implements Serializable {
        private static final long serialVersionUID = 1L;
        String number, type;
        double price;
        Room(String n, String t, double p){ number=n; type=t; price=p; }
        String toJson() {
            return String.format("{\"number\":\"%s\",\"type\":\"%s\",\"price\":%s}",
                    escape(number), escape(type), price);
        }
        private String escape(String s) { return s.replace("\"","\\\""); }
    }

    static class Booking implements Serializable {
        private static final long serialVersionUID = 1L;
        String customer, roomNumber, fromDate, toDate;
        Booking(String c, String r, String f, String t){ customer=c; roomNumber=r; fromDate=f; toDate=t; }
        String toJson(){
            return String.format("{\"customer\":\"%s\",\"roomNumber\":\"%s\",\"from\":\"%s\",\"to\":\"%s\"}",
                    escape(customer), escape(roomNumber), escape(fromDate), escape(toDate));
        }
        private String escape(String s) { return s.replace("\"","\\\""); }
    }

    static class DataStore implements Serializable {
        private static final long serialVersionUID = 1L;
        List<Room> rooms = new ArrayList<>();
        List<Booking> bookings = new ArrayList<>();

        void save() {
            try {
                File d = new File("data");
                if (!d.exists()) d.mkdirs();
                try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(DATA_FILE))) {
                    oos.writeObject(this);
                }
            } catch(Exception e) { e.printStackTrace(); }
        }

        static DataStore load(){
            try {
                if (DATA_FILE.exists()) {
                    try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(DATA_FILE))) {
                        return (DataStore) ois.readObject();
                    }
                }
            } catch (Exception e) { e.printStackTrace(); }
            return new DataStore();
        }
    }
}
