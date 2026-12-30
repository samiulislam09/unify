fn main() {
    if std::env::var("CARGO_CFG_TARGET_OS").unwrap() == "macos" {
        cc::Build::new()
            .file("src/platform/mac.m")
            .flag("-fobjc-arc")
            .compile("unify_platform");
        println!("cargo:rustc-link-lib=framework=AppKit");
        println!("cargo:rustc-link-lib=framework=ImageIO");
        println!("cargo:rustc-link-lib=framework=CoreGraphics");
        println!("cargo:rustc-link-lib=framework=IOKit");
        println!("cargo:rerun-if-changed=src/platform/mac.m");
    }
    if std::env::var("CARGO_CFG_TARGET_OS").unwrap() == "windows" {
        cc::Build::new()
            .file("src/platform/windows.c")
            .compile("unify_platform");
        println!("cargo:rustc-link-lib=user32");
        println!("cargo:rerun-if-changed=src/platform/windows.c");
    }
    tauri_build::build();
}
