package org.example.lr8;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;

public class P2PController {
    @FXML
    private TextField nicknameField;
    @FXML
    private TextField tcpPortField;
    @FXML
    private TextField remoteIpField;
    @FXML
    private TextField remotePortField;
    @FXML
    private ListView<String> onlineUsersList;
    @FXML
    private Label statusLabel;
    @FXML
    private Label callDurationLabel;

    private P2PNode p2pNode;
    private volatile boolean isListening = false;

    @FXML
    protected void startListening() {
        if (isListening) return;

        String nickname = nicknameField.getText();
        String tcpPortText = tcpPortField.getText();

        if (nickname.isEmpty() || tcpPortText.isEmpty()) {
            statusLabel.setText("Статус: введите ник и порт");
            return;
        }

        try {
            int tcpPort = Integer.parseInt(tcpPortText);
            p2pNode = new P2PNode(nickname, tcpPort, this);
            p2pNode.start();
            isListening = true;
            statusLabel.setText("Статус: прослушивание порта " + tcpPort);
        } catch (NumberFormatException e) {
            statusLabel.setText("Статус: некорректный порт");
        }
    }

    @FXML
    protected void stopListening() {
        if (p2pNode != null) {
            p2pNode.stop();
            p2pNode = null;
        }
        isListening = false;
        statusLabel.setText("Статус: приостановлено");
    }

    @FXML
    protected void initiateCall() {
        if (p2pNode == null) {
            statusLabel.setText("Статус: начните слушать первыми");
            return;
        }

        String remoteIp = remoteIpField.getText();
        String remotePortText = remotePortField.getText();

        if (remoteIp.isEmpty() || remotePortText.isEmpty()) {
            String selected = onlineUsersList.getSelectionModel().getSelectedItem();
            if (selected != null) {
                String[] parts = selected.split(" - ");
                if (parts.length >= 2) {
                    String[] addressParts = parts[1].split(":");
                    if (addressParts.length == 2) {
                        remoteIp = addressParts[0];
                        remotePortText = addressParts[1];
                    }
                }
            }
        }

        if (remoteIp.isEmpty() || remotePortText.isEmpty()) {
            statusLabel.setText("Статус: выберите пользователя или введите IP/Port");
            return;
        }

        try {
            int remotePort = Integer.parseInt(remotePortText);
            p2pNode.initiateCall(remoteIp, remotePort);
            statusLabel.setText("Статус: звонок " + remoteIp + ":" + remotePort);
        } catch (NumberFormatException e) {
            statusLabel.setText("Статус: невалидный удалённый порт");
        }
    }

    @FXML
    protected void endCall() {
        if (p2pNode != null) {
            p2pNode.endCall();
            statusLabel.setText("Статус: звонок завершен");
        }
    }

    public void updateOnlineUsers(java.util.List<String> users) {
        Platform.runLater(() -> {
            onlineUsersList.getItems().clear();
            onlineUsersList.getItems().addAll(users);
        });
    }

    public void updateStatus(String status) {
        Platform.runLater(() -> statusLabel.setText("Статус: " + status));
    }

    public void updateCallDuration(String duration) {
        Platform.runLater(() -> callDurationLabel.setText("Длительность звонка: " + duration));
    }
}