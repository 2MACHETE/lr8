package org.example.lr8;

import javax.sound.sampled.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

public class P2PNode {
    private String nickname;
    private int tcpPort;
    private P2PController controller;
    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private MulticastSocket multicastSocket;
    private DatagramSocket udpSocket;
    private Socket tcpSocket;
    private PrintWriter tcpOut;
    private BufferedReader tcpIn;
    private TargetDataLine microphone;
    private SourceDataLine speakers;
    private Thread multicastSender;
    private Thread multicastReceiver;
    private Thread tcpListener;
    private Thread udpReceiver;
    private Thread audioSender;
    private final List<String> onlineUsers = new CopyOnWriteArrayList<>();
    private final Map<String, Long> lastSeen = new HashMap<>();
    private volatile boolean inCall = false;
    private String remoteUdpHost;
    private int remoteUdpPort;
    private int localUdpPort;
    private volatile long callStartTime;
    private Thread callDurationUpdater;
    private static final String MULTICAST_ADDRESS = "230.0.0.1";
    private static final int MULTICAST_PORT = 8888;
    private static final int HEARTBEAT_INTERVAL = 15000;
    private static final int ANNOUNCE_INTERVAL = 4000;

    public P2PNode(String nickname, int tcpPort, P2PController controller) {
        this.nickname = nickname;
        this.tcpPort = tcpPort;
        this.controller = controller;
        this.localUdpPort = tcpPort + 1;
    }

    public void start() {
        running = true;
        try {
            serverSocket = new ServerSocket(tcpPort);
            multicastSocket = new MulticastSocket(MULTICAST_PORT);
            InetAddress group = InetAddress.getByName(MULTICAST_ADDRESS);
            multicastSocket.joinGroup(new InetSocketAddress(group, MULTICAST_PORT), null);
            udpSocket = new DatagramSocket(localUdpPort);

            tcpListener = new Thread(this::listenForTCPConnections);
            tcpListener.setDaemon(true);
            tcpListener.start();

            multicastReceiver = new Thread(this::receiveMulticastMessages);
            multicastReceiver.setDaemon(true);
            multicastReceiver.start();

            multicastSender = new Thread(this::sendAnnouncements);
            multicastSender.setDaemon(true);
            multicastSender.start();

            startHeartbeatChecker();

            initAudio();
        } catch (IOException e) {
            controller.updateStatus("Ошибка инициации: " + e.getMessage());
        }
    }

    private void initAudio() {
        try {
            AudioFormat format = new AudioFormat(8000, 16, 1, true, true);
            DataLine.Info micInfo = new DataLine.Info(TargetDataLine.class, format);
            microphone = (TargetDataLine) AudioSystem.getLine(micInfo);
            microphone.open(format);
            microphone.start();

            DataLine.Info speakerInfo = new DataLine.Info(SourceDataLine.class, format);
            speakers = (SourceDataLine) AudioSystem.getLine(speakerInfo);
            speakers.open(format);
            speakers.start();
        } catch (LineUnavailableException e) {
            controller.updateStatus("Ошибка аудио: " + e.getMessage());
        }
    }

    private void listenForTCPConnections() {
        while (running) {
            try {
                Socket clientSocket = serverSocket.accept();
                handleIncomingCall(clientSocket);
            } catch (IOException e) {
                if (running) {
                    controller.updateStatus("Ошибка принятия TCP: " + e.getMessage());
                }
            }
        }
    }

    private void handleIncomingCall(Socket socket) {
        try {
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
            PrintWriter out = new PrintWriter(socket.getOutputStream(), true);

            String message = in.readLine();
            if (message != null && message.startsWith("CALL_START")) {
                String[] parts = message.split(" ");
                if (parts.length >= 3) {
                    remoteUdpHost = socket.getInetAddress().getHostAddress();
                    remoteUdpPort = Integer.parseInt(parts[2]);
                    out.println("CALL_ACCEPTED " + localUdpPort);
                    tcpSocket = socket;
                    tcpIn = in;
                    tcpOut = out;
                    startCall();
                }
            }
        } catch (IOException e) {
            controller.updateStatus("Входящая ошибка: " + e.getMessage());
        }
    }

    public void initiateCall(String remoteIp, int remotePort) {
        try {
            tcpSocket = new Socket(remoteIp, remotePort);
            tcpOut = new PrintWriter(tcpSocket.getOutputStream(), true);
            tcpIn = new BufferedReader(new InputStreamReader(tcpSocket.getInputStream()));

            tcpOut.println("CALL_START " + nickname + " " + localUdpPort);

            String response = tcpIn.readLine();
            if (response != null && response.startsWith("CALL_ACCEPTED")) {
                String[] parts = response.split(" ");
                if (parts.length >= 2) {
                    remoteUdpHost = remoteIp;
                    remoteUdpPort = Integer.parseInt(parts[1]);
                    startCall();
                }
            }
        } catch (IOException e) {
            controller.updateStatus("Ошибка соединения: " + e.getMessage());
        }
    }

    private void startCall() {
        inCall = true;
        callStartTime = System.currentTimeMillis();
        controller.updateStatus("Звонок с " + remoteUdpHost);

        udpReceiver = new Thread(this::receiveAudio);
        udpReceiver.setDaemon(true);
        udpReceiver.start();

        audioSender = new Thread(this::sendAudio);
        audioSender.setDaemon(true);
        audioSender.start();

        callDurationUpdater = new Thread(() -> {
            while (inCall && running) {
                long duration = System.currentTimeMillis() - callStartTime;
                long seconds = (duration / 1000) % 60;
                long minutes = (duration / (1000 * 60)) % 60;
                long hours = duration / (1000 * 60 * 60);
                String timeStr = String.format("%02d:%02d:%02d", hours, minutes, seconds);
                controller.updateCallDuration(timeStr);
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        callDurationUpdater.setDaemon(true);
        callDurationUpdater.start();
    }

    private void sendAudio() {
        byte[] buffer = new byte[1024];
        while (inCall && running) {
            int bytesRead = microphone.read(buffer, 0, buffer.length);
            if (bytesRead > 0) {
                try {
                    DatagramPacket packet = new DatagramPacket(
                            buffer, bytesRead,
                            InetAddress.getByName(remoteUdpHost), remoteUdpPort
                    );
                    udpSocket.send(packet);
                } catch (IOException e) {
                    break;
                }
            }
        }
    }

    private void receiveAudio() {
        byte[] buffer = new byte[1024];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (inCall && running) {
            try {
                udpSocket.receive(packet);
                speakers.write(packet.getData(), 0, packet.getLength());
            } catch (IOException e) {
                break;
            }
        }
    }

    public void endCall() {
        inCall = false;
        if (tcpOut != null) {
            tcpOut.println("CALL_END");
        }
        try {
            if (tcpSocket != null) tcpSocket.close();
        } catch (IOException ignored) {}
        tcpSocket = null;
        controller.updateCallDuration("00:00:00");
        controller.updateStatus("Звонок завершен");
    }

    private void sendAnnouncements() {
        while (running) {
            try {
                String message = "HELLO " + nickname + " " +
                        InetAddress.getLocalHost().getHostAddress() + " " + tcpPort;
                byte[] data = message.getBytes();
                DatagramPacket packet = new DatagramPacket(
                        data, data.length,
                        InetAddress.getByName(MULTICAST_ADDRESS), MULTICAST_PORT
                );
                multicastSocket.send(packet);
                Thread.sleep(ANNOUNCE_INTERVAL);
            } catch (Exception e) {
                if (running) {
                    controller.updateStatus("Ошибка: " + e.getMessage());
                }
            }
        }
    }

    private void receiveMulticastMessages() {
        byte[] buffer = new byte[256];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        while (running) {
            try {
                multicastSocket.receive(packet);
                String message = new String(packet.getData(), 0, packet.getLength());
                if (message.startsWith("HELLO")) {
                    String[] parts = message.split(" ");
                    if (parts.length >= 4) {
                        String userNickname = parts[1];
                        String userIp = parts[2];
                        int userPort = Integer.parseInt(parts[3]);
                        String userEntry = userNickname + " - " + userIp + ":" + userPort;

                        if (!userNickname.equals(nickname)) {
                            lastSeen.put(userEntry, System.currentTimeMillis());
                            if (!onlineUsers.contains(userEntry)) {
                                onlineUsers.add(userEntry);
                                controller.updateOnlineUsers(new ArrayList<>(onlineUsers));
                            }
                        }
                    }
                }
            } catch (IOException e) {
                if (running) {
                    controller.updateStatus("Multicast receive error: " + e.getMessage());
                }
            }
        }
    }

    private void startHeartbeatChecker() {
        Thread heartbeatChecker = new Thread(() -> {
            while (running) {
                long now = System.currentTimeMillis();
                List<String> toRemove = new ArrayList<>();
                for (String user : onlineUsers) {
                    Long lastTime = lastSeen.get(user);
                    if (lastTime == null || now - lastTime > HEARTBEAT_INTERVAL) {
                        toRemove.add(user);
                    }
                }
                if (!toRemove.isEmpty()) {
                    onlineUsers.removeAll(toRemove);
                    for (String user : toRemove) {
                        lastSeen.remove(user);
                    }
                    controller.updateOnlineUsers(new ArrayList<>(onlineUsers));
                }
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        heartbeatChecker.setDaemon(true);
        heartbeatChecker.start();
    }

    public void stop() {
        running = false;
        inCall = false;
        try {
            if (microphone != null) microphone.close();
            if (speakers != null) speakers.close();
            if (serverSocket != null) serverSocket.close();
            if (multicastSocket != null) {
                multicastSocket.leaveGroup(new InetSocketAddress(
                        InetAddress.getByName(MULTICAST_ADDRESS), MULTICAST_PORT), null);
                multicastSocket.close();
            }
            if (udpSocket != null) udpSocket.close();
            if (tcpSocket != null) tcpSocket.close();
        } catch (IOException ignored) {}
        controller.updateCallDuration("00:00:00");
    }
}