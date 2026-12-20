use super::*;

/// Windows installs merge case aliases; standalone depots preserve manifest spelling.
#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub enum FilenamePolicy {
    #[default]
    Windows,
    Exact,
}

impl FilenamePolicy {
    pub fn normalize(self, manifest: &mut ContentManifest) {
        if self == Self::Windows {
            normalize_manifest_case_paths(manifest);
        }
    }
}

/// Resolve .. lexically from the link's parent, never from the depot root.
pub(super) fn relative_link_is_safe(name: &str, target: &str) -> bool {
    if target.is_empty() || target.starts_with('/') || target.starts_with('\\') || target.contains('\0') {
        return false;
    }
    let mut depth = Path::new(name).parent().map_or(0, |p| p.components().count());
    for component in Path::new(target).components() {
        match component {
            Component::Normal(_) => depth += 1,
            Component::CurDir => (),
            Component::ParentDir if depth > 0 => depth -= 1,
            _ => return false,
        }
    }
    true
}

/// Reject existing symlink parents (including dangling ones), and symlink leaves for regular
/// writes. Manifest links may replace their own previous leaf on resume.
pub(super) fn validate_write_path(root: &str, relative: &str, link: bool) -> Result<(), String> {
    let parts: Vec<_> = Path::new(relative).components().collect();
    let mut path = Path::new(root).to_path_buf();
    for (i, component) in parts.iter().enumerate() {
        path.push(component);
        match fs::symlink_metadata(&path) {
            Ok(meta) if meta.file_type().is_symlink() && !(link && i + 1 == parts.len()) => {
                return Err(format!("write_depot: refusing symlink path '{}'", path.display()));
            }
            Err(error) if error.kind() != std::io::ErrorKind::NotFound => {
                return Err(format!("write_depot: inspect '{}': {error}", path.display()));
            }
            _ => (),
        }
    }
    Ok(())
}

pub(super) fn policy_path_key(name: &str, policy: FilenamePolicy) -> String {
    let normalized: std::path::PathBuf = Path::new(name).components()
        .filter(|part| !matches!(part, Component::CurDir)).collect();
    let normalized = normalized.to_string_lossy();
    if policy == FilenamePolicy::Exact { normalized.into_owned() } else { folded_entry_key(&normalized) }
}

pub(super) fn reject_reserved_exact_paths(manifest: &ContentManifest) -> Result<(), String> {
    for file in &manifest.files {
        let first = Path::new(&file.filename).components()
            .find(|part| !matches!(part, Component::CurDir));
        if let Some(Component::Normal(name)) = first {
            let name = name.to_string_lossy();
            if name.eq_ignore_ascii_case(".DepotDownloader") || name.eq_ignore_ascii_case(".steamidra-clean-owner") {
                return Err(format!("exact filenames: manifest path '{}' conflicts with reserved download metadata", file.filename));
            }
        }
    }
    Ok(())
}

/// Follow the manifest's future links as well as existing links while interpreting .. .
/// Lexical normalization alone is insufficient: `deep/up/../x` can escape if `up -> ..`.
pub(super) fn validate_link_target(root: &str, name: &str, target: &str,
    links: &std::collections::HashMap<String, String>, policy: FilenamePolicy) -> Result<(), String> {
    let key = |p: &str| policy_path_key(p, policy);
    let parent = Path::new(name).parent().unwrap_or(Path::new(""));
    let combined = parent.join(target);
    let mut pending: std::collections::VecDeque<String> = combined.components()
        .map(|c| c.as_os_str().to_string_lossy().into_owned()).collect();
    let mut resolved = std::path::PathBuf::new();
    let mut hops = 0;
    while let Some(component) = pending.pop_front() {
        if component == "." { continue; }
        if component == ".." {
            if !resolved.pop() { return Err(format!("write_depot: escaping linktarget '{target}'")); }
            continue;
        }
        if Path::new(&component).is_absolute() { return Err(format!("write_depot: absolute linktarget '{target}'")); }
        resolved.push(&component);
        let relative = resolved.to_string_lossy();
        let replacement = if let Some(link) = links.get(&key(&relative)) {
            Some(link.clone())
        } else {
            fs::read_link(Path::new(root).join(&resolved)).ok().map(|p| p.to_string_lossy().into_owned())
        };
        if let Some(link) = replacement {
            hops += 1;
            if hops > 40 || Path::new(&link).is_absolute() {
                return Err(format!("write_depot: unsafe or cyclic linktarget '{target}'"));
            }
            resolved.pop();
            for part in Path::new(&link).components().rev() {
                pending.push_front(part.as_os_str().to_string_lossy().into_owned());
            }
        }
    }
    Ok(())
}

/// Journal reads/writes also stay inside the standalone destination. Reject a tampered cache
/// tree up front, before the downloader creates markers or fetches a manifest into it.
pub fn validate_exact_metadata(root: &str) -> Result<(), String> {
    let mut pending = vec![Path::new(root).join(".DepotDownloader"), Path::new(root).join(".steamidra-clean-owner")];
    while let Some(path) = pending.pop() {
        let metadata = match fs::symlink_metadata(&path) {
            Ok(metadata) => metadata,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => continue,
            Err(error) => return Err(format!("exact filenames: inspect download metadata: {error}")),
        };
        if metadata.file_type().is_symlink() {
            return Err(format!("exact filenames: refusing symlink in download metadata '{}'", path.display()));
        }
        if metadata.is_dir() {
            for entry in fs::read_dir(&path).map_err(|e| format!("exact filenames: inspect download metadata: {e}"))? {
                pending.push(entry.map_err(|e| format!("exact filenames: inspect download metadata: {e}"))?.path());
            }
        }
    }
    Ok(())
}

/// Capability checks use a private directory on the destination volume. RAII cleans it on every
/// error path. Run before requesting any content chunks, including a resumed download.
pub fn preflight_exact_destination(manifest: &ContentManifest, root: &str) -> Result<(), String> {
    reject_reserved_exact_paths(manifest)?;
    validate_exact_metadata(root)?;
    let mut spellings = std::collections::HashMap::new();
    let mut needs_case = false;
    for file in &manifest.files {
        for path in Path::new(&file.filename).ancestors().filter(|p| !p.as_os_str().is_empty()) {
            let name = path.to_string_lossy().into_owned();
            if let Some(previous) = spellings.insert(name.to_lowercase(), name.clone()) {
                needs_case |= previous != name;
            }
        }
    }
    let needs_links = manifest.files.iter().any(|f| !f.linktarget.is_empty());
    if !needs_case && !needs_links { return Ok(()); }
    fs::create_dir_all(root).map_err(|e| format!("exact filenames: destination: {e}"))?;
    let probe = Path::new(root).join(format!(".gn-capability-{:016x}", rand::random::<u64>()));
    fs::create_dir(&probe).map_err(|e| format!("exact filenames: destination probe: {e}"))?;
    struct Probe(std::path::PathBuf);
    impl Drop for Probe { fn drop(&mut self) { let _ = fs::remove_dir_all(&self.0); } }
    let _cleanup = Probe(probe.clone());
    if needs_case {
        let create = |name| OpenOptions::new().write(true).create_new(true).open(probe.join(name));
        create("Case").and_then(|_| create("case")).map_err(|e|
            format!("exact filenames: destination cannot store case-distinct names required by this depot; choose a case-sensitive filesystem ({e})"))?;
    }
    if needs_links {
        create_platform_symlink("target", &probe.join("link")).map_err(|e|
            format!("exact filenames: destination cannot create symbolic links required by this depot; choose a filesystem supporting symlinks ({e})"))?;
    }
    Ok(())
}

