use super::*;

pub(super) fn supplied_manifest(
    depot: &ResolvedDepotSpec,
) -> Result<Option<(Vec<u8>, ContentManifest)>, String> {
    let Some(path) = depot.supplied_manifest_path.as_deref() else {
        return Ok(None);
    };
    let metadata =
        fs::metadata(path).map_err(|_| "supplied manifest is unavailable".to_string())?;
    if !metadata.is_file() || metadata.len() > 256 * 1024 * 1024 {
        return Err("supplied manifest exceeds size limit or is not a file".into());
    }
    let raw = read_cached_manifest(Path::new(path))
        .ok_or_else(|| "supplied manifest could not be read".to_string())?;
    let parsed =
        ContentManifest::parse(&raw).ok_or_else(|| "supplied manifest is malformed".to_string())?;
    if parsed.metadata.depot_id != depot.depot_id
        || parsed.metadata.gid_manifest != depot.manifest_id
    {
        return Err("supplied manifest depot/build identity mismatch".into());
    }
    Ok(Some((raw, parsed)))
}

