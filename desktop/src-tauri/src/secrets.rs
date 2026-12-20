use std::sync::Mutex;
use tauri::{AppHandle, State};

pub struct SecretLock(pub Mutex<()>);

impl Default for SecretLock {
    fn default() -> Self {
        Self(Mutex::new(()))
    }
}

#[cfg(target_os = "windows")]
mod backend {
    use keyring::Entry;

    const SERVICE: &str = "focusflow";
    const USER: &str = "refresh";

    fn entry() -> Result<Entry, String> {
        Entry::new(SERVICE, USER).map_err(|err| err.to_string())
    }

    pub fn get(_app: &tauri::AppHandle) -> Result<Option<String>, String> {
        match entry()?.get_password() {
            Ok(secret) if !secret.is_empty() => Ok(Some(secret)),
            Ok(_) => Ok(None),
            Err(keyring::Error::NoEntry) => Ok(None),
            Err(err) => Err(err.to_string()),
        }
    }

    pub fn set(_app: &tauri::AppHandle, token: &str) -> Result<(), String> {
        entry()?.set_password(token).map_err(|err| err.to_string())
    }

    pub fn delete(_app: &tauri::AppHandle) -> Result<(), String> {
        match entry()?.delete_credential() {
            Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
            Err(err) => Err(err.to_string()),
        }
    }
}

#[cfg(any(not(target_os = "windows"), test))]
mod file_store {
    use std::fs::{self, OpenOptions};
    use std::io::{self, Write};
    use std::path::{Path, PathBuf};
    use std::sync::atomic::{AtomicU64, Ordering};

    #[cfg(unix)]
    use std::os::unix::fs::{OpenOptionsExt, PermissionsExt};

    const SECRET_FILE_NAME: &str = "refresh-token";
    static TMP_COUNTER: AtomicU64 = AtomicU64::new(0);

    pub fn secret_path(dir: &Path) -> PathBuf {
        dir.join(SECRET_FILE_NAME)
    }

    pub fn read_secret(dir: &Path) -> Result<Option<String>, String> {
        match fs::read_to_string(secret_path(dir)) {
            Ok(contents) => {
                let trimmed = contents.trim();
                if trimmed.is_empty() {
                    Ok(None)
                } else {
                    Ok(Some(trimmed.to_string()))
                }
            }
            Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(None),
            Err(err) => Err(err.to_string()),
        }
    }

    pub fn write_secret(dir: &Path, token: &str) -> Result<(), String> {
        fs::create_dir_all(dir).map_err(|err| err.to_string())?;
        #[cfg(unix)]
        {
            let _ = fs::set_permissions(dir, fs::Permissions::from_mode(0o700));
        }

        let seq = TMP_COUNTER.fetch_add(1, Ordering::Relaxed);
        let pid = std::process::id();
        let tmp_path = dir.join(format!("{SECRET_FILE_NAME}.tmp.{pid}.{seq}"));
        let target_path = secret_path(dir);

        let write_result = (|| -> io::Result<()> {
            let mut opts = OpenOptions::new();
            opts.write(true).create_new(true);
            #[cfg(unix)]
            {
                opts.mode(0o600);
            }
            let mut file = opts.open(&tmp_path)?;
            file.write_all(token.as_bytes())?;
            file.sync_all()?;
            drop(file);

            #[cfg(unix)]
            {
                fs::set_permissions(&tmp_path, fs::Permissions::from_mode(0o600))?;
            }

            fs::rename(&tmp_path, &target_path)?;
            Ok(())
        })();

        if let Err(err) = write_result {
            let _ = fs::remove_file(&tmp_path);
            return Err(err.to_string());
        }

        Ok(())
    }

    pub fn delete_secret(dir: &Path) -> Result<(), String> {
        match fs::remove_file(secret_path(dir)) {
            Ok(()) => Ok(()),
            Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(()),
            Err(err) => Err(err.to_string()),
        }
    }
}

#[cfg(not(target_os = "windows"))]
mod backend {
    use tauri::Manager;

    use super::file_store;

    pub fn get(app: &tauri::AppHandle) -> Result<Option<String>, String> {
        let dir = app.path().app_data_dir().map_err(|err| err.to_string())?;
        file_store::read_secret(&dir)
    }

    pub fn set(app: &tauri::AppHandle, token: &str) -> Result<(), String> {
        let dir = app.path().app_data_dir().map_err(|err| err.to_string())?;
        file_store::write_secret(&dir, token)
    }

    pub fn delete(app: &tauri::AppHandle) -> Result<(), String> {
        let dir = app.path().app_data_dir().map_err(|err| err.to_string())?;
        file_store::delete_secret(&dir)
    }
}

fn lock_secret(lock: &SecretLock) -> Result<std::sync::MutexGuard<'_, ()>, String> {
    lock.0
        .lock()
        .map_err(|_| "secret lock poisoned".to_string())
}

#[tauri::command]
pub fn secret_get(app: AppHandle, lock: State<'_, SecretLock>) -> Result<Option<String>, String> {
    let _guard = lock_secret(&lock)?;
    backend::get(&app)
}

#[tauri::command]
pub fn secret_set(
    app: AppHandle,
    lock: State<'_, SecretLock>,
    token: String,
) -> Result<(), String> {
    let _guard = lock_secret(&lock)?;
    backend::set(&app, &token)
}

#[tauri::command]
pub fn secret_delete(app: AppHandle, lock: State<'_, SecretLock>) -> Result<(), String> {
    let _guard = lock_secret(&lock)?;
    backend::delete(&app)
}

#[cfg(test)]
mod tests {
    use std::fs;
    use std::time::{SystemTime, UNIX_EPOCH};

    use super::file_store;

    fn unique_temp_dir(label: &str) -> std::path::PathBuf {
        let elapsed = SystemTime::now().duration_since(UNIX_EPOCH);
        let nanos = elapsed.map(|d| d.as_nanos()).unwrap_or(0);
        let pid = std::process::id();
        std::env::temp_dir().join(format!("focusflow-secret-test-{label}-{pid}-{nanos}"))
    }

    #[test]
    fn should_write_read_overwrite_and_delete_secret_file() {
        let dir = unique_temp_dir("roundtrip");

        assert_eq!(file_store::read_secret(&dir).unwrap(), None);

        file_store::write_secret(&dir, "token-v1").unwrap();
        assert_eq!(
            file_store::read_secret(&dir).unwrap().as_deref(),
            Some("token-v1")
        );

        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let meta = fs::metadata(file_store::secret_path(&dir)).unwrap();
            let mode = meta.permissions().mode() & 0o777;
            assert_eq!(mode, 0o600);
        }

        file_store::write_secret(&dir, "token-v2").unwrap();
        assert_eq!(
            file_store::read_secret(&dir).unwrap().as_deref(),
            Some("token-v2")
        );

        file_store::delete_secret(&dir).unwrap();
        assert_eq!(file_store::read_secret(&dir).unwrap(), None);
        // Deleting a missing file is idempotent.
        file_store::delete_secret(&dir).unwrap();

        let _ = fs::remove_dir_all(&dir);
    }
}
