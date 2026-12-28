package xyz.draumaz.tandem;

interface IRadio {
    void destroy() = 16777114;
    String hotspot(String command, String session) = 1;
    String join(String ssid) = 2;
    String currentSsid() = 3;
    String bluetoothAddress() = 4;
    String hotspotProfile() = 5;
    String saveProfile(String profile) = 6;
}
