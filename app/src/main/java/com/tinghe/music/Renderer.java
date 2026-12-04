package com.tinghe.music;

import android.content.Context;
import android.net.wifi.WifiManager;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

final class Renderer {
    private static final String TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1";
    private static final String RENDERING = "urn:schemas-upnp-org:service:RenderingControl:1";
    private static final String TOPOLOGY = "urn:schemas-upnp-org:service:ZoneGroupTopology:1";
    private static final int SONOS_PORT = 1400;
    private static final String SONOS_DESCRIPTOR = "/xml/device_description.xml";

    record Device(String id, String name, String model, URI location, URI transport,
                  URI rendering, URI topology) {
        boolean sonos() { return topology != null && !id.isEmpty(); }
        String label() { return model.isEmpty() || name.contains(model) ? name : name + " · " + model; }
    }

    record State(String transport, String uri, long position, long duration) {}

    static URI sonosAddress(String value) {
        String address = value.trim();
        URI uri = URI.create(address.contains("://") ? address : "http://" + address);
        String host = uri.getHost();
        if (!"http".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !host.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}")) {
            throw new IllegalArgumentException("请输入 Sonos 的局域网 IPv4 地址");
        }
        try {
            if (!InetAddress.getByName(host).isSiteLocalAddress()) {
                throw new IllegalArgumentException("请使用局域网 IPv4 地址");
            }
        } catch (IOException invalid) {
            throw new IllegalArgumentException("IP 地址无效", invalid);
        }
        int port = uri.getPort() == -1 ? SONOS_PORT : uri.getPort();
        if (port < 1 || port > 65535) throw new IllegalArgumentException("端口应在 1 到 65535 之间");
        String path = uri.getRawPath();
        return URI.create("http://" + host + ":" + port
                + (path.isEmpty() || path.equals("/") ? SONOS_DESCRIPTOR : path));
    }

    static Device connectSonos(URI location) throws Exception {
        Device device = describe(location);
        if (!device.sonos()) throw new IOException("该地址没有提供 Sonos 播放服务");
        return device;
    }

    static Device connectDlna(URI location) throws Exception {
        return describe(location);
    }

    static List<Device> discover(Context context) throws IOException {
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock = wifi == null ? null : wifi.createMulticastLock("Tinghe-SSDP");
        Map<URI, Device> devices = new LinkedHashMap<>();
        java.util.Set<URI> locations = new java.util.LinkedHashSet<>();
        if (lock != null) lock.acquire();
        try (DatagramSocket socket = new DatagramSocket()) {
            InetAddress group = InetAddress.getByName("239.255.255.250");
            for (String type : new String[] {"urn:schemas-upnp-org:device:ZonePlayer:1",
                    "urn:schemas-upnp-org:device:MediaRenderer:1"}) {
                String request = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"
                        + "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + type + "\r\n\r\n";
                byte[] bytes = request.getBytes(StandardCharsets.US_ASCII);
                socket.send(new DatagramPacket(bytes, bytes.length, group, 1900));
            }
            long end = android.os.SystemClock.elapsedRealtime() + 2_450;
            while (locations.size() < 32 && android.os.SystemClock.elapsedRealtime() < end) {
                socket.setSoTimeout((int) Math.max(1, end - android.os.SystemClock.elapsedRealtime()));
                DatagramPacket packet = new DatagramPacket(new byte[8_192], 8_192);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException exhausted) {
                    break;
                }
                String reply = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII);
                for (String line : reply.split("\\r?\\n")) {
                    if (!line.toLowerCase(Locale.ROOT).startsWith("location:")) continue;
                    try {
                        URI location = URI.create(line.substring(9).trim());
                        if ("http".equals(location.getScheme()) && location.getUserInfo() == null
                                && packet.getAddress().getHostAddress().equals(location.getHost())) {
                            locations.add(location);
                        }
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }
        for (URI location : locations) {
            try {
                Device device = describe(location);
                devices.put(device.transport(), device);
            } catch (Exception ignored) {
                // One offline or incompatible device must not hide the others.
            }
        }
        return new ArrayList<>(devices.values());
    }

    private static Device describe(URI location) throws Exception {
        HttpURLConnection connection = localConnection(location);
        Document descriptor;
        try {
            int status = connection.getResponseCode();
            if (status != 200) throw new IOException("Device description returned HTTP " + status);
            try (InputStream input = connection.getInputStream()) {
                descriptor = xml(Catalog.read(input, 1_000_000));
            }
        } finally {
            connection.disconnect();
        }
        String name = value(descriptor, "roomName");
        String model = value(descriptor, "modelName");
        String id = value(descriptor, "UDN").replaceFirst("^uuid:", "");
        URI transport = service(descriptor, location, TRANSPORT);
        if (transport == null) throw new IOException("No playback service");
        if (name.isEmpty()) name = value(descriptor, "friendlyName");
        if (name.isEmpty()) name = location.getHost();
        return new Device(id, name, model, location,
                transport, service(descriptor, location, RENDERING), service(descriptor, location, TOPOLOGY));
    }

    static Device coordinator(Device device) throws Exception {
        if (!device.sonos()) return device;
        Document reply = action(device.topology(), TOPOLOGY, "GetZoneGroupState", "");
        Document groups = xml(value(reply, "ZoneGroupState"));
        NodeList groupNodes = groups.getElementsByTagName("ZoneGroup");
        for (int i = 0; i < groupNodes.getLength(); i++) {
            Element group = (Element) groupNodes.item(i);
            NodeList members = group.getElementsByTagName("ZoneGroupMember");
            Element leader = null;
            Element target = null;
            for (int j = 0; j < members.getLength(); j++) {
                Element member = (Element) members.item(j);
                String id = member.getAttribute("UUID");
                if (id.equals(device.id())) target = member;
                if (id.equals(group.getAttribute("Coordinator"))) leader = member;
            }
            if (target == null || leader == null || leader == target) continue;
            URI leaderLocation = URI.create(leader.getAttribute("Location"));
            String host = leaderLocation.getHost();
            if (!"http".equals(leaderLocation.getScheme()) || host == null || !host.matches("[0-9.]+")
                    || leaderLocation.getUserInfo() != null || !InetAddress.getByName(host).isSiteLocalAddress()) {
                throw new IOException("Invalid Sonos coordinator address");
            }
            return describe(leaderLocation);
        }
        return device;
    }

    static void load(Device device, Catalog.Track track, String uri) throws Exception {
        String metadata = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"1\" parentID=\"0\" restricted=\"1\"><dc:title>" + escape(track.title())
                + "</dc:title><upnp:artist>" + escape(track.artist())
                + "</upnp:artist><upnp:class>object.item.audioItem.musicTrack</upnp:class>"
                + "<res protocolInfo=\"http-get:*:" + escape(track.type()) + ":*\">" + escape(uri)
                + "</res></item></DIDL-Lite>";
        try {
            transport(device, "SetAVTransportURI", arg("CurrentURI", uri) + arg("CurrentURIMetaData", metadata));
        } catch (SoapError unsupported) {
            transport(device, "SetAVTransportURI", arg("CurrentURI", uri) + arg("CurrentURIMetaData", ""));
        }
        play(device);
    }

    static void play(Device device) throws Exception { transport(device, "Play", arg("Speed", "1")); }
    static void pause(Device device) throws Exception { transport(device, "Pause", ""); }
    static void stop(Device device) throws Exception { transport(device, "Stop", ""); }

    static void seek(Device device, long millis) throws Exception {
        long seconds = millis / 1000;
        String time = String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        transport(device, "Seek", arg("Unit", "REL_TIME") + arg("Target", time));
    }

    static State state(Device device) throws Exception {
        Document state = transport(device, "GetTransportInfo", "");
        Document position = transport(device, "GetPositionInfo", "");
        return new State(value(state, "CurrentTransportState"), value(position, "TrackURI"),
                millis(value(position, "RelTime")), millis(value(position, "TrackDuration")));
    }

    static String occupancyLabel(State remote, String ourUri) {
        if (remote == null) return "";
        String uri = remote.uri() == null ? "" : remote.uri().trim();
        if (uri.isEmpty()) return "";
        if (ourUri != null && !ourUri.isEmpty() && ourUri.equals(uri)) return "";
        String lower = uri.toLowerCase(Locale.ROOT);
        if (lower.startsWith("x-sonos-htastream:")) return "正被电视占用（HDMI / 光纤）";
        if (lower.startsWith("x-rincon-stream:")) return "正被线路输入占用";
        if (lower.startsWith("x-sonos-vli:") || lower.contains("airplay")) return "正被 AirPlay / 其他设备占用";
        if (lower.startsWith("x-sonos-spotify:")) return "正被 Spotify 占用";
        if (lower.startsWith("x-sonosapi-stream:") || lower.startsWith("x-sonosapi-radio:")) return "正在播放网络电台";
        String transport = remote.transport() == null ? "" : remote.transport();
        if ("PLAYING".equals(transport) || "TRANSITIONING".equals(transport)) return "正被其他设备占用";
        return "";
    }

    static int volume(Device device) throws Exception {
        if (device.rendering() == null) throw new IOException("No volume control");
        Document reply = action(device.rendering(), RENDERING, "GetVolume",
                arg("InstanceID", "0") + arg("Channel", "Master"));
        return Integer.parseInt(value(reply, "CurrentVolume"));
    }

    static void volume(Device device, int volume) throws Exception {
        if (device.rendering() == null) throw new IOException("No volume control");
        action(device.rendering(), RENDERING, "SetVolume",
                arg("InstanceID", "0") + arg("Channel", "Master") + arg("DesiredVolume", Integer.toString(volume)));
    }

    private static Document transport(Device device, String command, String args) throws Exception {
        return action(device.transport(), TRANSPORT, command, arg("InstanceID", "0") + args);
    }

    private static Document action(URI endpoint, String service, String command, String args) throws Exception {
        HttpURLConnection connection = localConnection(endpoint);
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
        connection.setRequestProperty("SOAPACTION", "\"" + service + "#" + command + "\"");
        String message = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\""
                + " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body>"
                + "<u:" + command + " xmlns:u=\"" + service + "\">" + args + "</u:" + command + ">"
                + "</s:Body></s:Envelope>";
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(bytes.length);
        try {
            try (var output = connection.getOutputStream()) { output.write(bytes); }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new SoapError(command, status);
            try (InputStream input = connection.getInputStream()) {
                return xml(Catalog.read(input, 1_000_000));
            }
        } finally {
            connection.disconnect();
        }
    }

    private static class SoapError extends IOException {
        SoapError(String command, int status) { super(command + " returned HTTP " + status); }
    }

    private static HttpURLConnection localConnection(URI uri) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection(Proxy.NO_PROXY);
        connection.setConnectTimeout(1_500);
        connection.setReadTimeout(2_500);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static Document xml(String body) throws Exception {
        String uppercase = body.toUpperCase(Locale.ROOT);
        if (uppercase.contains("<!DOCTYPE") || uppercase.contains("<!ENTITY")) throw new IOException("DTD is not allowed");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        return factory.newDocumentBuilder().parse(new InputSource(new StringReader(body)));
    }

    private static String value(Node root, String name) {
        NodeList results = root instanceof Document doc ? doc.getElementsByTagNameNS("*", name)
                : ((Element) root).getElementsByTagNameNS("*", name);
        return results.getLength() == 0 ? "" : results.item(0).getTextContent().trim();
    }

    private static URI service(Document description, URI base, String type) {
        NodeList entries = description.getElementsByTagNameNS("*", "service");
        for (int i = 0; i < entries.getLength(); i++) {
            Node service = entries.item(i);
            if (!type.equals(value(service, "serviceType"))) continue;
            String path = value(service, "controlURL");
            if (path.isEmpty()) return null;
            URI uri = base.resolve(path);
            if (base.getAuthority().equals(uri.getAuthority()) && base.getScheme().equals(uri.getScheme())) return uri;
        }
        return null;
    }

    private static String arg(String key, String value) { return "<" + key + ">" + escape(value) + "</" + key + ">"; }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static long millis(String time) {
        try {
            double seconds = 0;
            for (String part : time.split(":")) seconds = 60 * seconds + Double.parseDouble(part);
            return Math.round(seconds * 1000);
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }
}
