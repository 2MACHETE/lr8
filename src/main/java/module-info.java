module org.example.lr8 {
    requires javafx.controls;
    requires javafx.fxml;
    requires java.desktop;

    opens org.example.lr8 to javafx.fxml;
    exports org.example.lr8;
}