use crate::*;
use tauri_plugin_updater::{Update, UpdaterExt};

#[derive(Default)]
pub struct Updates {
    pub status: Mutex<Value>,
    gate: tokio::sync::Mutex<Option<(Update, Option<Vec<u8>>)>>,
}

fn release_asset(url: &tauri::Url) -> bool {
    url.origin().ascii_serialization() == "https://github.com"
        && url.username().is_empty()
        && url.password().is_none()
        && url
            .path()
            .starts_with("/samiulislam09/unify/releases/download/")
}

impl Updates {
    fn set(&self, message: &str, version: Option<&String>, busy: bool) {
        *self.status.lock() = json!({"text":message,"version":version,"busy":busy});
    }
    pub async fn run(&self, h: &Hub, install: Option<&str>) -> Result<()> {
        let app = h.app.as_ref().context("desktop")?;
        let mut gate = self.gate.try_lock().context("busy")?;
        if let Some(v) = install {
            let (update, bytes) = gate.as_mut().context("check for an update first")?;
            ensure!(update.version == v);
            if !h.jobs.lock().is_empty() {
                self.set(
                    "Finish transfers before restarting.",
                    Some(&update.version),
                    false,
                );
                return Ok(());
            }
            self.set("Verifying and installing…", None, true);
            let result = match bytes.take() {
                Some(bytes) => update.install(bytes),
                None => update.download_and_install(|_, _| {}, || {}).await,
            };
            if result.is_ok() {
                app.restart()
            }
            self.set(
                "Installation failed. Check the release signature and app folder permissions.",
                None,
                false,
            );
            *gate = None;
            return Ok(());
        }
        self.set("Checking GitHub Releases…", None, true);
        let checked = async {
            let updater = app
                .updater_builder()
                .timeout(Duration::from_secs(120))
                .build()?;
            let update = tokio::time::timeout(Duration::from_secs(20), updater.check()).await??;
            if let Some(u) = &update {
                ensure!(release_asset(&u.download_url));
            }
            Ok::<_, anyhow::Error>(update)
        }
        .await;
        match checked {
            Err(_) => {
                let existing = gate.as_ref().map(|(u, _)| &u.version);
                self.set(
                    "Could not check GitHub. Check internet access and the published update feed.",
                    existing,
                    false,
                );
            }
            Ok(None) => {
                *gate = None;
                self.set("You’re up to date.", None, false);
            }
            Ok(Some(update)) => {
                if gate
                    .as_ref()
                    .is_some_and(|(u, b)| u.version == update.version && b.is_some())
                {
                    self.set("Verified update ready.", Some(&update.version), false);
                    return Ok(());
                }
                let mut bytes = None;
                if h.db.lock().settings.updates {
                    self.set("Downloading signed update…", None, true);
                    if let Ok(data) = update.download(|_, _| {}, || {}).await {
                        bytes = Some(data)
                    } else {
                        *gate = None;
                        self.set(
                            "Download or signature verification failed. Nothing was installed.",
                            None,
                            false,
                        );
                        return Ok(());
                    }
                }
                self.set(
                    if bytes.is_some() {
                        "Verified update ready."
                    } else {
                        "Update available."
                    },
                    Some(&update.version),
                    false,
                );
                *gate = Some((update, bytes));
            }
        }
        Ok(())
    }
}
pub async fn monitor(h: Arc<Hub>) {
    let mut next = 0;
    loop {
        let enabled = h.db.lock().settings.updates;
        if !enabled {
            next = 0
        } else if now() >= next {
            let _ = h.updates.run(&h, None).await;
            next = now() + 86_400_000;
        }
        tokio::time::sleep(Duration::from_secs(60)).await;
    }
}

#[cfg(test)]
#[test]
fn restrict_release_source() {
    for (url, expected) in [
        (
            "https://github.com/samiulislam09/unify/releases/download/v1/app.tar.gz",
            true,
        ),
        (
            "http://github.com/samiulislam09/unify/releases/download/v1/app",
            false,
        ),
        (
            "https://github.com/other/unify/releases/download/v1/app",
            false,
        ),
        (
            "https://github.com.example.org/samiulislam09/unify/releases/download/v1/app",
            false,
        ),
    ] {
        assert_eq!(release_asset(&tauri::Url::parse(url).unwrap()), expected);
    }
}
