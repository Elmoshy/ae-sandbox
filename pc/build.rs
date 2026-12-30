fn main() {
    #[cfg(windows)]
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut res = winresource::WindowsResource::new();
        res.set_icon("assets/aespeaker.ico");
        res.set("ProductName", "Æ SANDBOX");
        res.set("FileDescription", "Æ SANDBOX");
        res.set("CompanyName", "Elmoshy");
        res.set("FileVersion", "2.0.0.0");
        res.set("ProductVersion", "2.0.0.0");
        let _ = res.compile();
    }
}
