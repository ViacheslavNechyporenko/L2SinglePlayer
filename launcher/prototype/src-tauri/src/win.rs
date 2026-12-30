// Small Win32 helpers shared by the process modules: owned handles, wide strings, random bytes,
// SHA-256 and DPAPI (BCrypt / Crypt32), FILETIME, process parents (ToolHelp), code pages, base64url, time.

use std::collections::HashMap;
use std::ffi::OsStr;
use std::io;
use std::os::windows::ffi::OsStrExt;
use std::time::{SystemTime, UNIX_EPOCH};

use windows::core::PCWSTR;
use windows::Win32::Foundation::{CloseHandle, LocalFree, FILETIME, HANDLE, HLOCAL};
use windows::Win32::Globalization::{GetOEMCP, MultiByteToWideChar, MB_ERR_INVALID_CHARS};
use windows::Win32::Security::Cryptography::{
    BCryptGenRandom, BCryptHash, CryptProtectData, CryptUnprotectData, BCRYPT_SHA256_ALG_HANDLE,
    BCRYPT_USE_SYSTEM_PREFERRED_RNG, CRYPTPROTECT_UI_FORBIDDEN, CRYPT_INTEGER_BLOB,
};
use windows::Win32::System::Diagnostics::ToolHelp::{
    CreateToolhelp32Snapshot, Process32FirstW, Process32NextW, PROCESSENTRY32W, TH32CS_SNAPPROCESS,
};

/// A kernel handle closed exactly once, on drop.
#[derive(Debug)]
pub struct OwnedHandle(HANDLE);

// SAFETY: a kernel handle is a process-wide number; the wrapper never aliases a closed handle
// because it closes the handle only in Drop.
unsafe impl Send for OwnedHandle {}
// SAFETY: the Win32 calls made with the handle (wait, query, terminate) are thread-safe.
unsafe impl Sync for OwnedHandle {}

impl OwnedHandle {
    pub fn new(handle: HANDLE) -> Self {
        Self(handle)
    }

    pub fn raw(&self) -> HANDLE {
        self.0
    }
}

impl Drop for OwnedHandle {
    fn drop(&mut self) {
        if !self.0.is_invalid() {
            // SAFETY: the handle is owned by this wrapper and still open.
            let _ = unsafe { CloseHandle(self.0) };
        }
    }
}

/// NUL-terminated UTF-16 for Win32 W functions.
pub fn wide(text: &OsStr) -> Vec<u16> {
    text.encode_wide().chain(std::iter::once(0)).collect()
}

fn ntstatus(status: windows::Win32::Foundation::NTSTATUS, what: &str) -> io::Result<()> {
    if status.0 < 0 {
        Err(io::Error::other(format!("{what} failed: NTSTATUS 0x{:08X}", status.0 as u32)))
    } else {
        Ok(())
    }
}

pub fn random_bytes(len: usize) -> io::Result<Vec<u8>> {
    let mut buffer = vec![0u8; len];
    // SAFETY: the buffer is valid for its whole length.
    let status = unsafe { BCryptGenRandom(None, &mut buffer, BCRYPT_USE_SYSTEM_PREFERRED_RNG) };
    ntstatus(status, "BCryptGenRandom")?;
    Ok(buffer)
}

pub fn sha256(data: &[u8]) -> io::Result<[u8; 32]> {
    let mut out = [0u8; 32];
    // SAFETY: the pseudo-handle needs no open/close (Windows 10+); both slices are valid.
    let status = unsafe { BCryptHash(BCRYPT_SHA256_ALG_HANDLE, None, data, &mut out) };
    ntstatus(status, "BCryptHash")?;
    Ok(out)
}

pub fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Random UUID v4 (RFC 9562), lower-case.
pub fn new_uuid_v4() -> io::Result<String> {
    let mut b = random_bytes(16)?;
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    let h = hex(&b);
    Ok(format!("{}-{}-{}-{}-{}", &h[0..8], &h[8..12], &h[12..16], &h[16..20], &h[20..32]))
}

const B64URL: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

/// base64url without padding (RFC 4648, section 5).
pub fn base64url(bytes: &[u8]) -> String {
    let mut out = String::with_capacity(bytes.len().div_ceil(3) * 4);
    for chunk in bytes.chunks(3) {
        let n = match chunk.len() {
            3 => (u32::from(chunk[0]) << 16) | (u32::from(chunk[1]) << 8) | u32::from(chunk[2]),
            2 => (u32::from(chunk[0]) << 16) | (u32::from(chunk[1]) << 8),
            _ => u32::from(chunk[0]) << 16,
        };
        let digits = chunk.len() + 1;
        for i in 0..digits {
            let index = (n >> (18 - 6 * i)) & 0x3f;
            out.push(char::from(B64URL[index as usize]));
        }
    }
    out
}

/// Inverse of `base64url`; padding is not accepted.
pub fn base64url_decode(text: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(text.len() * 3 / 4);
    let mut acc: u32 = 0;
    let mut bits = 0u32;
    for c in text.bytes() {
        let v = B64URL.iter().position(|&x| x == c)? as u32;
        acc = (acc << 6) | v;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push(((acc >> bits) & 0xff) as u8);
        }
    }
    if bits >= 6 {
        return None;
    }
    Some(out)
}

fn blob(data: &[u8]) -> CRYPT_INTEGER_BLOB {
    CRYPT_INTEGER_BLOB {
        cbData: data.len() as u32,
        pbData: data.as_ptr() as *mut u8,
    }
}

fn take_blob(out: CRYPT_INTEGER_BLOB) -> Vec<u8> {
    // SAFETY: Crypt32 allocated `cbData` bytes at `pbData` with LocalAlloc; they are copied, then freed.
    unsafe {
        let data = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
        let _ = LocalFree(Some(HLOCAL(out.pbData as *mut core::ffi::c_void)));
        data
    }
}

/// DPAPI, current user, no UI (plan 3.5: the launcher keeps the control token this way).
pub fn dpapi_protect(data: &[u8]) -> io::Result<Vec<u8>> {
    let input = blob(data);
    let mut out = CRYPT_INTEGER_BLOB::default();
    // SAFETY: input points to `data`, out receives a LocalAlloc buffer.
    unsafe {
        CryptProtectData(&input, PCWSTR::null(), None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out)?;
    }
    Ok(take_blob(out))
}

pub fn dpapi_unprotect(data: &[u8]) -> io::Result<Vec<u8>> {
    let input = blob(data);
    let mut out = CRYPT_INTEGER_BLOB::default();
    // SAFETY: as in dpapi_protect.
    unsafe {
        CryptUnprotectData(&input, None, None, None, None, CRYPTPROTECT_UI_FORBIDDEN, &mut out)?;
    }
    Ok(take_blob(out))
}

pub fn filetime_u64(ft: FILETIME) -> u64 {
    (u64::from(ft.dwHighDateTime) << 32) | u64::from(ft.dwLowDateTime)
}

/// pid -> parent pid of every process right now (ToolHelp snapshot).
pub fn process_parents() -> io::Result<HashMap<u32, u32>> {
    // SAFETY: the snapshot handle is owned below; the entry has its size set.
    unsafe {
        let snapshot = OwnedHandle::new(CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)?);
        let mut entry = PROCESSENTRY32W {
            dwSize: std::mem::size_of::<PROCESSENTRY32W>() as u32,
            ..Default::default()
        };
        let mut map = HashMap::new();
        if Process32FirstW(snapshot.raw(), &mut entry).is_ok() {
            loop {
                map.insert(entry.th32ProcessID, entry.th32ParentProcessID);
                if Process32NextW(snapshot.raw(), &mut entry).is_err() {
                    break;
                }
            }
        }
        Ok(map)
    }
}

/// True if `pid` or one of its ancestors is in `roots` (at most 32 steps, cycles stop the walk).
pub fn descends_from(pid: u32, roots: &dyn Fn(u32) -> bool, parents: &HashMap<u32, u32>) -> bool {
    let mut current = pid;
    for _ in 0..32 {
        if roots(current) {
            return true;
        }
        match parents.get(&current) {
            Some(&parent) if parent != 0 && parent != current => current = parent,
            _ => return false,
        }
    }
    false
}

pub fn oem_codepage() -> u32 {
    // SAFETY: no arguments.
    unsafe { GetOEMCP() }
}

/// Strict decode in a Windows code page; None if a byte is invalid there.
pub fn decode_codepage(codepage: u32, bytes: &[u8]) -> Option<String> {
    if bytes.is_empty() {
        return Some(String::new());
    }
    // SAFETY: slices are valid; the first call asks for the length.
    unsafe {
        let len = MultiByteToWideChar(codepage, MB_ERR_INVALID_CHARS, bytes, None);
        if len <= 0 {
            return None;
        }
        let mut buffer = vec![0u16; len as usize];
        let written = MultiByteToWideChar(codepage, MB_ERR_INVALID_CHARS, bytes, Some(&mut buffer));
        if written <= 0 {
            return None;
        }
        buffer.truncate(written as usize);
        String::from_utf16(&buffer).ok()
    }
}

pub fn unix_ms_now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| u64::try_from(d.as_millis()).unwrap_or(u64::MAX))
        .unwrap_or(0)
}

/// ISO 8601 in UTC with milliseconds, e.g. `2026-12-04T10:15:30.123Z`.
pub fn iso_utc(unix_ms: u64) -> String {
    let secs = unix_ms / 1000;
    let ms = unix_ms % 1000;
    let days = (secs / 86_400) as i64;
    let rem = secs % 86_400;
    // Civil date from days since 1970-01-01 (H. Hinnant's algorithm).
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = doy - (153 * mp + 2) / 5 + 1;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    let year = yoe + era * 400 + i64::from(month <= 2);
    format!(
        "{year:04}-{month:02}-{day:02}T{:02}:{:02}:{:02}.{ms:03}Z",
        rem / 3600,
        (rem % 3600) / 60,
        rem % 60
    )
}

pub fn iso_now() -> String {
    iso_utc(unix_ms_now())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn base64url_round_trip_and_known_values() {
        assert_eq!(base64url(b""), "");
        assert_eq!(base64url(b"f"), "Zg");
        assert_eq!(base64url(b"fo"), "Zm8");
        assert_eq!(base64url(b"foo"), "Zm9v");
        assert_eq!(base64url(&[0xfb, 0xff]), "-_8");
        for len in 0..40usize {
            let data: Vec<u8> = (0..len).map(|i| (i * 37 + 11) as u8).collect();
            assert_eq!(base64url_decode(&base64url(&data)).unwrap(), data);
        }
        assert!(base64url_decode("Zg=").is_none());
        assert!(base64url_decode("Z").is_none());
    }

    #[test]
    fn sha256_known_value() {
        assert_eq!(
            hex(&sha256(b"abc").unwrap()),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn uuid_has_version_and_variant() {
        let id = new_uuid_v4().unwrap();
        assert_eq!(id.len(), 36);
        assert_eq!(&id[14..15], "4");
        assert!(matches!(&id[19..20], "8" | "9" | "a" | "b"));
    }

    #[test]
    fn dpapi_round_trip() {
        let secret = b"token-for-the-fake-server";
        let protected = dpapi_protect(secret).unwrap();
        assert_ne!(protected.as_slice(), secret.as_slice());
        assert_eq!(dpapi_unprotect(&protected).unwrap(), secret);
    }

    #[test]
    fn iso_dates() {
        assert_eq!(iso_utc(0), "1970-01-01T00:00:00.000Z");
        assert_eq!(iso_utc(951_782_400_000), "2000-02-29T00:00:00.000Z");
        assert_eq!(iso_utc(1_796_379_330_123), "2026-12-04T10:15:30.123Z");
    }

    #[test]
    fn descends_from_walks_parents() {
        let parents: HashMap<u32, u32> = [(10, 5), (5, 1), (1, 0), (7, 7)].into_iter().collect();
        assert!(descends_from(10, &|p| p == 5, &parents));
        assert!(!descends_from(10, &|p| p == 99, &parents));
        assert!(!descends_from(7, &|p| p == 1, &parents));
    }

    #[test]
    fn utf8_code_page_decodes_strictly() {
        assert_eq!(decode_codepage(65001, "ёЁ".as_bytes()).unwrap(), "ёЁ");
        assert!(decode_codepage(65001, &[0xff, 0xfe, 0x41]).is_none());
    }
}
