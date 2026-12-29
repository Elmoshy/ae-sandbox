fn main() {
    #[cfg(windows)]
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut res = winresource::WindowsResource::new();
        res.set("ProductName", "AE Speaker Server");
        res.set("FileDescription", "AE Speaker v2 Server (Audio + PC Control + Live Keyboard)");
        res.set("FileVersion", "2.0.0.0");
        res.set("ProductVersion", "2.0.0.0");
        let _ = res.compile();
    }
}
