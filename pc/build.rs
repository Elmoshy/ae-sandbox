fn main() {
    #[cfg(windows)]
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut res = winresource::WindowsResource::new();
        res.set_icon("assets/aespeaker.ico");
        res.set("ProductName", "Æ Speaker Server");
        res.set("FileDescription", "Æ Speaker v2 Server");
        res.set("FileVersion", "2.0.0.0");
        res.set("ProductVersion", "2.0.0.0");
        let _ = res.compile();
    }
}
