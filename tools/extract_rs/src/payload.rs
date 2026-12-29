//! Full-OTA extraction support: pull boot/xbl_config/uefi partitions from a
//! payload.bin, payload-based OTA ZIP, or direct OTA ZIP containing boot.img.

use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::path::{Path, PathBuf};

use anyhow::Context;
use flate2::read::DeflateDecoder;

pub const PAYLOAD_MAGIC: &[u8; 4] = b"CrAU";
const ZIP_MAGIC: &[u8; 4] = &[0x50, 0x4B, 0x03, 0x04];
const ZIP_CENSIG: u32 = 0x0201_4b50;
const ZIP_LOCSIG: u32 = 0x0403_4b50;
const ZIP_ENDSIG: u32 = 0x0605_4b50;
const ZIP64_ENDSIG: u32 = 0x0606_4b50;
const ZIP64_LOCSIG: u32 = 0x0706_4b50;
const ZIP_ENDHDR: usize = 22;
const ZIP64_LOCHDR: usize = 20;
const ZIP_TAIL_MAX: u64 = 65536 + ZIP_ENDHDR as u64;
const ZIP_CD_MAX_BYTES: u64 = 128 * 1024 * 1024;
const ZIP_METHOD_STORED: u16 = 0;
const ZIP_METHOD_DEFLATED: u16 = 8;
const DIRECT_ZIP_ENTRIES: [&str; 3] = ["boot.img", "xbl_config.img", "uefi.img"];

struct ZipEntry {
    name: String,
    local_header_offset: u64,
    compressed_size: u64,
    uncompressed_size: u64,
    method: u16,
}

fn read_u16_le(bytes: &[u8], pos: usize) -> anyhow::Result<u16> {
    let slice: [u8; 2] = bytes
        .get(pos..pos + 2)
        .and_then(|s| s.try_into().ok())
        .ok_or_else(|| anyhow::anyhow!("truncated ZIP field at offset {pos}"))?;
    Ok(u16::from_le_bytes(slice))
}

fn read_u32_le(bytes: &[u8], pos: usize) -> anyhow::Result<u32> {
    let slice: [u8; 4] = bytes
        .get(pos..pos + 4)
        .and_then(|s| s.try_into().ok())
        .ok_or_else(|| anyhow::anyhow!("truncated ZIP field at offset {pos}"))?;
    Ok(u32::from_le_bytes(slice))
}

fn read_u64_le(bytes: &[u8], pos: usize) -> anyhow::Result<u64> {
    let slice: [u8; 8] = bytes
        .get(pos..pos + 8)
        .and_then(|s| s.try_into().ok())
        .ok_or_else(|| anyhow::anyhow!("truncated ZIP field at offset {pos}"))?;
    Ok(u64::from_le_bytes(slice))
}

fn read_central_directory(file: &mut File, file_len: u64) -> anyhow::Result<Vec<ZipEntry>> {
    if file_len < ZIP_ENDHDR as u64 {
        anyhow::bail!("failed to locate ZIP Central Directory (file too short)");
    }
    let tail_len = file_len.min(ZIP_TAIL_MAX) as usize;
    file.seek(SeekFrom::End(-(tail_len as i64)))?;
    let mut tail = vec![0u8; tail_len];
    file.read_exact(&mut tail)?;

    let mut eocd_pos = None;
    for pos in (0..=tail.len() - ZIP_ENDHDR).rev() {
        if read_u32_le(&tail, pos)? == ZIP_ENDSIG {
            let comment_len = read_u16_le(&tail, pos + 20)? as usize;
            if pos + ZIP_ENDHDR + comment_len == tail.len() {
                eocd_pos = Some(pos);
                break;
            }
        }
    }
    let pos = eocd_pos.ok_or_else(|| anyhow::anyhow!("failed to locate ZIP Central Directory"))?;

    let mut cd_size = u64::from(read_u32_le(&tail, pos + 12)?);
    let mut cd_offset = u64::from(read_u32_le(&tail, pos + 16)?);
    if cd_size == u64::from(u32::MAX) || cd_offset == u64::from(u32::MAX) {
        if pos < ZIP64_LOCHDR || read_u32_le(&tail, pos - ZIP64_LOCHDR)? != ZIP64_LOCSIG {
            anyhow::bail!("missing ZIP64 end of central directory locator");
        }
        let zip64_eocd_offset = read_u64_le(&tail, pos - ZIP64_LOCHDR + 8)?;
        if zip64_eocd_offset
            .checked_add(56)
            .is_none_or(|e| e > file_len)
        {
            anyhow::bail!("ZIP64 end of central directory offset out of range");
        }
        file.seek(SeekFrom::Start(zip64_eocd_offset))?;
        let mut rec = [0u8; 56];
        file.read_exact(&mut rec)?;
        if read_u32_le(&rec, 0)? != ZIP64_ENDSIG {
            anyhow::bail!("invalid ZIP64 end of central directory record");
        }
        cd_size = read_u64_le(&rec, 40)?;
        cd_offset = read_u64_le(&rec, 48)?;
    }

    if cd_size == 0
        || cd_size > ZIP_CD_MAX_BYTES
        || cd_offset.checked_add(cd_size).is_none_or(|e| e > file_len)
    {
        anyhow::bail!("invalid ZIP Central Directory bounds");
    }

    file.seek(SeekFrom::Start(cd_offset))?;
    let mut cd = vec![0u8; cd_size as usize];
    file.read_exact(&mut cd)?;

    let mut entries = Vec::new();
    let mut cur = 0usize;
    while cur + 46 <= cd.len() {
        if read_u32_le(&cd, cur)? != ZIP_CENSIG {
            break;
        }
        let method = read_u16_le(&cd, cur + 10)?;
        let mut compressed_size = u64::from(read_u32_le(&cd, cur + 20)?);
        let mut uncompressed_size = u64::from(read_u32_le(&cd, cur + 24)?);
        let name_len = read_u16_le(&cd, cur + 28)? as usize;
        let extra_len = read_u16_le(&cd, cur + 30)? as usize;
        let comment_len = read_u16_le(&cd, cur + 32)? as usize;
        let mut local_header_offset = u64::from(read_u32_le(&cd, cur + 42)?);

        let name_start = cur + 46;
        let Some(name_end) = name_start.checked_add(name_len) else {
            break;
        };
        let Some(extra_end) = name_end.checked_add(extra_len) else {
            break;
        };
        let Some(next) = extra_end.checked_add(comment_len) else {
            break;
        };
        if next > cd.len() {
            break;
        }

        let name = String::from_utf8_lossy(&cd[name_start..name_end]).into_owned();
        if (name == "payload.bin" || DIRECT_ZIP_ENTRIES.contains(&name.as_str()))
            && (uncompressed_size == u64::from(u32::MAX)
                || compressed_size == u64::from(u32::MAX)
                || local_header_offset == u64::from(u32::MAX))
        {
            let mut ep = name_end;
            while ep + 4 <= extra_end {
                let id = read_u16_le(&cd, ep)?;
                let sz = read_u16_le(&cd, ep + 2)? as usize;
                let data_start = ep + 4;
                let Some(data_end) = data_start.checked_add(sz) else {
                    break;
                };
                if data_end > extra_end {
                    break;
                }
                if id == 0x0001 {
                    let mut fp = data_start;
                    if uncompressed_size == u64::from(u32::MAX) && fp + 8 <= data_end {
                        uncompressed_size = read_u64_le(&cd, fp)?;
                        fp += 8;
                    }
                    if compressed_size == u64::from(u32::MAX) && fp + 8 <= data_end {
                        compressed_size = read_u64_le(&cd, fp)?;
                        fp += 8;
                    }
                    if local_header_offset == u64::from(u32::MAX) && fp + 8 <= data_end {
                        local_header_offset = read_u64_le(&cd, fp)?;
                    }
                    break;
                }
                ep = data_end;
            }
        }
        entries.push(ZipEntry {
            name,
            local_header_offset,
            compressed_size,
            uncompressed_size,
            method,
        });
        cur = next;
    }
    Ok(entries)
}

fn extract_zip_entry(
    file: &mut File,
    file_len: u64,
    entry: &ZipEntry,
    out_path: &Path,
) -> anyhow::Result<()> {
    if entry.method != ZIP_METHOD_STORED && entry.method != ZIP_METHOD_DEFLATED {
        anyhow::bail!(
            "unsupported compression method {} for '{}' in OTA ZIP",
            entry.method,
            entry.name
        );
    }
    if entry.name == "boot.img" && entry.uncompressed_size == 0 {
        anyhow::bail!("ZIP entry 'boot.img' is empty");
    }
    if entry.method == ZIP_METHOD_STORED && entry.compressed_size != entry.uncompressed_size {
        anyhow::bail!(
            "invalid Stored entry sizes for '{}': compressed={}, uncompressed={}",
            entry.name,
            entry.compressed_size,
            entry.uncompressed_size
        );
    }
    if entry
        .local_header_offset
        .checked_add(30)
        .is_none_or(|e| e > file_len)
    {
        anyhow::bail!("invalid local header offset for '{}'", entry.name);
    }
    file.seek(SeekFrom::Start(entry.local_header_offset))?;
    let mut local_hdr = [0u8; 30];
    file.read_exact(&mut local_hdr)?;
    if read_u32_le(&local_hdr, 0)? != ZIP_LOCSIG {
        anyhow::bail!("invalid local file header signature for '{}'", entry.name);
    }
    let name_len = u64::from(read_u16_le(&local_hdr, 26)?);
    let extra_len = u64::from(read_u16_le(&local_hdr, 28)?);
    let data_start = entry
        .local_header_offset
        .checked_add(30)
        .and_then(|v| v.checked_add(name_len))
        .and_then(|v| v.checked_add(extra_len))
        .ok_or_else(|| anyhow::anyhow!("local header offset overflow for '{}'", entry.name))?;
    if data_start
        .checked_add(entry.compressed_size)
        .is_none_or(|e| e > file_len)
    {
        anyhow::bail!("ZIP entry '{}' extends past end of archive", entry.name);
    }

    file.seek(SeekFrom::Start(data_start))?;
    let mut out = File::create(out_path)
        .with_context(|| format!("failed to create '{}'", out_path.display()))?;
    let written = match entry.method {
        ZIP_METHOD_STORED => std::io::copy(&mut file.take(entry.compressed_size), &mut out)
            .with_context(|| format!("failed to extract Stored entry '{}'", entry.name))?,
        ZIP_METHOD_DEFLATED => {
            let mut decoder = DeflateDecoder::new(file.take(entry.compressed_size));
            std::io::copy(&mut decoder, &mut out)
                .with_context(|| format!("failed to inflate entry '{}'", entry.name))?
        }
        _ => unreachable!(),
    };
    if written != entry.uncompressed_size {
        anyhow::bail!(
            "extracted size mismatch for '{}': got {written} bytes, expected {}",
            entry.name,
            entry.uncompressed_size
        );
    }
    Ok(())
}

/// Returns true when `input` is a local ZIP archive (not an HTTP(S) URL).
pub fn is_local_zip(input: &str) -> bool {
    if input.starts_with("http://") || input.starts_with("https://") {
        return false;
    }
    let Ok(mut file) = File::open(input) else {
        return false;
    };
    let mut head = [0u8; 4];
    file.read(&mut head).unwrap_or(0) == 4 && head == *ZIP_MAGIC
}

pub type ExtractedZipInputs = (PathBuf, Option<PathBuf>, Option<PathBuf>);

/// Inspect a local OTA ZIP and extract `boot.img` (plus optional
/// `xbl_config.img` and `uefi.img`) when it does not carry `payload.bin`.
///
/// Returns `Ok(None)` if `payload.bin` is present so callers keep using the
/// standard payload extraction path.
pub fn extract_local_direct_zip_inputs(
    input: &str,
    out_dir: &Path,
) -> anyhow::Result<Option<ExtractedZipInputs>> {
    let mut file = File::open(input).with_context(|| format!("failed to open '{input}'"))?;
    let file_len = file
        .metadata()
        .with_context(|| format!("failed to stat '{input}'"))?
        .len();
    let entries = read_central_directory(&mut file, file_len)?;
    if entries.iter().any(|entry| entry.name == "payload.bin") {
        return Ok(None);
    }
    let Some(boot_entry) = entries.iter().find(|entry| entry.name == "boot.img") else {
        anyhow::bail!("OTA ZIP '{input}' does not contain 'payload.bin' or 'boot.img'");
    };
    let xbl_entry = entries.iter().find(|entry| entry.name == "xbl_config.img");
    let uefi_entry = entries.iter().find(|entry| entry.name == "uefi.img");

    std::fs::create_dir_all(out_dir)
        .with_context(|| format!("failed to create '{}'", out_dir.display()))?;

    let mut created: Vec<PathBuf> = Vec::new();
    let result = (|| {
        let boot_out = out_dir.join("boot.img");
        created.push(boot_out.clone());
        extract_zip_entry(&mut file, file_len, boot_entry, &boot_out)?;

        let xbl_out = if let Some(entry) = xbl_entry {
            let path = out_dir.join("xbl_config.img");
            created.push(path.clone());
            extract_zip_entry(&mut file, file_len, entry, &path)?;
            Some(path)
        } else {
            None
        };
        let uefi_out = if let Some(entry) = uefi_entry {
            let path = out_dir.join("uefi.img");
            created.push(path.clone());
            extract_zip_entry(&mut file, file_len, entry, &path)?;
            Some(path)
        } else {
            None
        };
        Ok((boot_out, xbl_out, uefi_out))
    })();

    if result.is_err() {
        for path in created {
            let _ = std::fs::remove_file(path);
        }
    }
    result.map(Some)
}

/// Detect a payload.bin or OTA ZIP by magic bytes.
pub fn looks_like_payload(path: &str) -> bool {
    // payload-extract supports HTTP(S) payload sources directly.
    if path.starts_with("http://") || path.starts_with("https://") {
        return true;
    }
    let path = Path::new(path);
    let Ok(mut file) = File::open(path) else {
        return false;
    };
    let mut head = [0u8; 4];
    if file.read(&mut head).unwrap_or(0) < 4 {
        return false;
    }
    head == *PAYLOAD_MAGIC || head == *ZIP_MAGIC
}

/// Read only the payload header and manifest (no data download), enough to
/// list partitions.  Works for local payload.bin / OTA ZIP files too.
pub fn open_payload_meta(input: &str) -> anyhow::Result<payload_extract::payload::PayloadView> {
    payload_extract::input::open(input, false, None)
        .with_context(|| format!("failed to read payload metadata '{input}'"))
}

/// Open a payload for extraction, downloading only the operation data of the
/// requested partitions.  An empty partition list would download the entire
/// payload, so callers must pass [`analysis_partition_names`]' output.
pub fn open_payload_for(
    input: &str,
    out_dir: &Path,
    partitions: &[String],
    on_progress: Option<payload_extract::input::ProgressCallback>,
) -> anyhow::Result<payload_extract::payload::PayloadView> {
    let opts = payload_extract::input::OpenOptions {
        temp_dir: Some(out_dir.to_path_buf()),
        download_progress: on_progress,
        ..Default::default()
    };
    payload_extract::input::open_for_extract_with(input, partitions, &opts)
        .with_context(|| format!("failed to open payload '{input}'"))
}

/// Partitions the analysis needs: boot (kernel image; BTF/kallsyms source)
/// plus xbl_config (FDT memory map) and uefi (platform memory-map table) when
/// present. The GKI init_boot partition only carries the generic ramdisk and is
/// not an analysis input.
pub fn analysis_partition_names(
    payload: &payload_extract::payload::PayloadView,
) -> anyhow::Result<Vec<String>> {
    let available: Vec<String> = payload
        .partitions()
        .iter()
        .map(|p| p.partition_name.clone())
        .collect();
    if !available.iter().any(|n| n == "boot") {
        anyhow::bail!(
            "payload has no boot partition; init_boot only holds the GKI \
             ramdisk and cannot be analyzed"
        );
    }
    let mut want: Vec<String> = vec!["boot".to_string()];
    if available.iter().any(|n| n == "xbl_config") {
        want.push("xbl_config".to_string());
    }
    if available.iter().any(|n| n == "uefi") {
        want.push("uefi".to_string());
    }
    Ok(want)
}

/// Extract the requested partitions from an opened payload into `out_dir` and
/// return the produced files.
pub fn extract_partitions(
    payload: &payload_extract::payload::PayloadView,
    out_dir: &Path,
    partitions: &[String],
) -> anyhow::Result<Vec<PathBuf>> {
    std::fs::create_dir_all(out_dir)
        .with_context(|| format!("failed to create '{}'", out_dir.display()))?;
    let config = payload_extract::extract::ExtractConfig {
        verify_ops: false,
        threads: 0,
        quiet: true,
        source_dir: None,
        out_config: None,
        progress: None,
    };
    payload_extract::extract::extract_partitions(payload, out_dir, partitions, &config)
        .context("failed to extract partitions")?;
    let mut produced = Vec::new();
    for partition in partitions {
        let mut found: Vec<PathBuf> = Vec::new();
        for entry in std::fs::read_dir(out_dir).with_context(|| "read out dir")? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().into_owned();
            if name == *partition || name == format!("{partition}.img") {
                found.push(entry.path());
            }
        }
        match found.len() {
            0 => anyhow::bail!("partition '{partition}' not present in payload"),
            1 => produced.push(found.remove(0)),
            _ => anyhow::bail!("multiple outputs for partition '{partition}'"),
        }
    }
    Ok(produced)
}

/// Pick the analysis inputs from a full OTA payload: the boot partition
/// (kernel image; BTF/kallsyms source) plus xbl_config (FDT memory map) and
/// uefi (platform memory-map table) when present. The GKI init_boot partition
/// only carries the generic ramdisk and is not an analysis input.
pub fn extract_analysis_inputs(
    payload: &payload_extract::payload::PayloadView,
    out_dir: &Path,
) -> anyhow::Result<(PathBuf, Option<PathBuf>, Option<PathBuf>)> {
    let want = analysis_partition_names(payload)?;
    let produced = extract_partitions(payload, out_dir, &want)?;
    let pick = |prefix: &str| -> Option<PathBuf> {
        produced
            .iter()
            .find(|p| {
                p.file_name()
                    .map(|n| {
                        let n = n.to_string_lossy();
                        n == prefix || n == format!("{prefix}.img")
                    })
                    .unwrap_or(false)
            })
            .cloned()
    };
    let boot_out =
        pick("boot").ok_or_else(|| anyhow::anyhow!("boot partition output not found"))?;
    let xbl_out = pick("xbl_config");
    let uefi_out = pick("uefi");
    Ok((boot_out, xbl_out, uefi_out))
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::Compression;
    use flate2::write::DeflateEncoder;
    use std::io::Write;

    fn build_zip(entries: &[(&str, &[u8], bool)]) -> Vec<u8> {
        let mut archive = Vec::new();
        let mut central = Vec::new();
        for &(name, data, stored) in entries {
            let (method, payload) = if stored {
                (ZIP_METHOD_STORED, data.to_vec())
            } else {
                let mut encoder = DeflateEncoder::new(Vec::new(), Compression::default());
                encoder.write_all(data).unwrap();
                (ZIP_METHOD_DEFLATED, encoder.finish().unwrap())
            };
            let local_offset = archive.len() as u32;
            let name_bytes = name.as_bytes();
            archive.extend_from_slice(&ZIP_LOCSIG.to_le_bytes());
            archive.extend_from_slice(&20u16.to_le_bytes()); // version needed
            archive.extend_from_slice(&0u16.to_le_bytes()); // flags
            archive.extend_from_slice(&method.to_le_bytes());
            archive.extend_from_slice(&0u32.to_le_bytes()); // mod time/date
            archive.extend_from_slice(&0u32.to_le_bytes()); // crc32 (unchecked)
            archive.extend_from_slice(&(payload.len() as u32).to_le_bytes());
            archive.extend_from_slice(&(data.len() as u32).to_le_bytes());
            archive.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            archive.extend_from_slice(&0u16.to_le_bytes()); // extra len
            archive.extend_from_slice(name_bytes);
            archive.extend_from_slice(&payload);

            central.extend_from_slice(&ZIP_CENSIG.to_le_bytes());
            central.extend_from_slice(&20u16.to_le_bytes()); // version made by
            central.extend_from_slice(&20u16.to_le_bytes()); // version needed
            central.extend_from_slice(&0u16.to_le_bytes()); // flags
            central.extend_from_slice(&method.to_le_bytes());
            central.extend_from_slice(&0u32.to_le_bytes()); // mod time/date
            central.extend_from_slice(&0u32.to_le_bytes()); // crc32
            central.extend_from_slice(&(payload.len() as u32).to_le_bytes());
            central.extend_from_slice(&(data.len() as u32).to_le_bytes());
            central.extend_from_slice(&(name_bytes.len() as u16).to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes()); // extra len
            central.extend_from_slice(&0u16.to_le_bytes()); // comment len
            central.extend_from_slice(&0u16.to_le_bytes()); // disk number
            central.extend_from_slice(&0u16.to_le_bytes()); // internal attrs
            central.extend_from_slice(&0u32.to_le_bytes()); // external attrs
            central.extend_from_slice(&local_offset.to_le_bytes());
            central.extend_from_slice(name_bytes);
        }

        let cd_offset = archive.len() as u32;
        let cd_size = central.len() as u32;
        let count = entries.len() as u16;
        archive.extend_from_slice(&central);
        archive.extend_from_slice(&ZIP_ENDSIG.to_le_bytes());
        archive.extend_from_slice(&0u16.to_le_bytes()); // disk
        archive.extend_from_slice(&0u16.to_le_bytes()); // cd disk
        archive.extend_from_slice(&count.to_le_bytes());
        archive.extend_from_slice(&count.to_le_bytes());
        archive.extend_from_slice(&cd_size.to_le_bytes());
        archive.extend_from_slice(&cd_offset.to_le_bytes());
        archive.extend_from_slice(&0u16.to_le_bytes()); // comment len
        archive
    }

    fn temp_test_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("lspriv-payload-{tag}-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn direct_zip_extracts_stored_and_deflated_entries() {
        let dir = temp_test_dir("direct");
        let zip_path = dir.join("ota.zip");
        let out_dir = dir.join("out");
        let boot = vec![0x42u8; 4096];
        let xbl = b"xbl-config-fdt".to_vec();
        let uefi = b"uefi-memmap-data".to_vec();
        std::fs::write(
            &zip_path,
            build_zip(&[
                ("boot.img", &boot, false),
                ("xbl_config.img", &xbl, true),
                ("uefi.img", &uefi, false),
            ]),
        )
        .unwrap();

        let extracted = extract_local_direct_zip_inputs(zip_path.to_str().unwrap(), &out_dir)
            .expect("direct zip extraction must succeed")
            .expect("direct zip without payload.bin must return Some");
        assert_eq!(std::fs::read(extracted.0).unwrap(), boot);
        assert_eq!(std::fs::read(extracted.1.unwrap()).unwrap(), xbl);
        assert_eq!(std::fs::read(extracted.2.unwrap()).unwrap(), uefi);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn direct_zip_returns_none_when_payload_bin_present() {
        let dir = temp_test_dir("payload-priority");
        let zip_path = dir.join("ota.zip");
        let out_dir = dir.join("out");
        std::fs::write(
            &zip_path,
            build_zip(&[
                ("boot.img", b"direct-boot", true),
                ("payload.bin", b"CrAUplaceholder", true),
            ]),
        )
        .unwrap();

        let result = extract_local_direct_zip_inputs(zip_path.to_str().unwrap(), &out_dir)
            .expect("ZIP with payload.bin must not error");
        assert!(result.is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn direct_zip_errors_without_payload_or_boot() {
        let dir = temp_test_dir("missing");
        let zip_path = dir.join("ota.zip");
        let out_dir = dir.join("out");
        std::fs::write(&zip_path, build_zip(&[("metadata.txt", b"empty", true)])).unwrap();

        let err = extract_local_direct_zip_inputs(zip_path.to_str().unwrap(), &out_dir)
            .expect_err("ZIP without payload.bin or boot.img must fail");
        let msg = err.to_string();
        assert!(
            msg.contains("payload.bin") && msg.contains("boot.img"),
            "unexpected error: {msg}"
        );
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn direct_zip_rejects_corrupt_deflate_and_cleans_up() {
        let dir = temp_test_dir("corrupt");
        let zip_path = dir.join("ota.zip");
        let out_dir = dir.join("out");
        let boot = vec![0x5Au8; 1024];
        let mut zip = build_zip(&[("boot.img", &boot, false)]);
        let name_len = read_u16_le(&zip, 26).unwrap() as usize;
        let data_start = 30 + name_len;
        zip[data_start] ^= 0xFF;
        zip[data_start + 1] ^= 0xFF;
        std::fs::write(&zip_path, zip).unwrap();

        assert!(extract_local_direct_zip_inputs(zip_path.to_str().unwrap(), &out_dir).is_err());
        assert!(!out_dir.join("boot.img").exists());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
