#[test]
fn exact_plan_preserves_manifest_spelling() {
    let dir = temp_dir("exact_manifest_spelling");
    fs::create_dir_all(&dir).unwrap();
    let mut manifest = ContentManifest::default();
    manifest.files.push(crate::store_dl::steam::content_manifest::FileMapping {
        filename: "game/ReadMe".into(), ..Default::default()
    });
    manifest.files.push(crate::store_dl::steam::content_manifest::FileMapping {
        filename: "game/readme".into(), ..Default::default()
    });
    FilenamePolicy::Exact.normalize(&mut manifest);
    assert_eq!(manifest.files.len(), 2);
    let plan = plan_depot_write_with_policy(&manifest, &[0; 32], 1, dir.to_str().unwrap(), 1, FilenamePolicy::Exact).unwrap();
    assert_eq!(plan.actions[0].path(), dir.join("game/ReadMe").to_str().unwrap());
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn symlink_target_cannot_escape_through_another_link() {
    use crate::store_dl::steam::content_manifest::FileMapping;
    let dir = temp_dir("link_target_escape");
    let manifest = ContentManifest { files: vec![
        FileMapping { filename: "deep/up".into(), linktarget: "..".into(), ..Default::default() },
        FileMapping { filename: "escape".into(), linktarget: "deep/up/../outside".into(), ..Default::default() },
    ], ..Default::default() };
    assert!(plan_depot_write_with_policy(&manifest, &[0; 32], 1, dir.to_str().unwrap(), 1, FilenamePolicy::Exact).is_err());
}

#[test]
fn exact_plan_rejects_existing_case_alias_on_insensitive_volume() {
    let dir = temp_dir("exact_existing_case_alias");
    fs::create_dir_all(dir.join("Game")).unwrap();
    let insensitive = dir.join("game").exists();
    let manifest = delta_manifest(vec![delta_file("game/file", vec![])]);
    let plan = plan_depot_write_with_policy(&manifest, &[0; 32], 1, dir.to_str().unwrap(), 1, FilenamePolicy::Exact);
    assert_eq!(plan.is_err(), insensitive);
    fs::remove_dir_all(dir).unwrap();
}

#[cfg(unix)]
#[test]
fn exact_symlink_layout_resumes_a_dangling_relative_link() {
    use crate::store_dl::steam::content_manifest::FileMapping;
    let dir = temp_dir("exact_symlink_resume");
    let manifest = ContentManifest { files: vec![
        FileMapping { filename: "bin/tool".into(), linktarget: "../lib/tool".into(), ..Default::default() },
    ], ..Default::default() };
    for _ in 0..2 {
        let result = write_depot_sequential(&manifest, &[0; 32], &CdnClient::new(""), &[srv("cdn.example")],
            dir.to_str().unwrap(), DepotWriteOptions { filename_policy: FilenamePolicy::Exact, ..Default::default() });
        assert!(result.ok(), "{}", result.error);
        assert_eq!(fs::read_link(dir.join("bin/tool")).unwrap(), Path::new("../lib/tool"));
    }
    assert_eq!(fs::read_dir(&dir).unwrap().count(), 1, "probe directory must be removed");
    fs::remove_dir_all(dir).unwrap();
}

#[cfg(unix)]
#[test]
fn exact_preflight_rejects_symlinked_download_metadata() {
    let dir = temp_dir("exact_metadata_link");
    fs::create_dir_all(dir.join(".DepotDownloader")).unwrap();
    std::os::unix::fs::symlink(std::env::temp_dir(), dir.join(".DepotDownloader/completed")).unwrap();
    assert!(preflight_exact_destination(&ContentManifest::default(), dir.to_str().unwrap()).is_err());
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn exact_manifest_cannot_overwrite_download_metadata() {
    for name in [".DepotDownloader/depot.config", "./.depotdownloader", ".steamidra-clean-owner"] {
        let manifest = delta_manifest(vec![delta_file(name, vec![])]);
        assert!(plan_depot_write_with_policy(&manifest, &[0; 32], 1, "/tmp/exact-reserved", 1, FilenamePolicy::Exact).is_err(), "{name}");
        assert!(preflight_exact_destination(&manifest, "/tmp/exact-reserved").is_err(), "{name}");
    }
}

#[test]
fn manifest_symlink_parent_cannot_hide_behind_dot_components() {
    use crate::store_dl::steam::content_manifest::FileMapping;
    let manifest = ContentManifest { files: vec![
        FileMapping { filename: "./link".into(), linktarget: "destination".into(), ..Default::default() },
        FileMapping { filename: "link/file".into(), ..Default::default() },
    ], ..Default::default() };
    assert!(plan_depot_write_with_policy(&manifest, &[0; 32], 1, "/tmp/exact-dots", 1, FilenamePolicy::Exact).is_err());
}

#[test]
fn exact_preflight_detects_case_support_and_cleans_probe() {
    use crate::store_dl::steam::content_manifest::FileMapping;
    let dir = temp_dir("exact_preflight_case");
    fs::create_dir_all(&dir).unwrap();
    fs::write(dir.join("CaseTest"), b"probe").unwrap();
    let insensitive = dir.join("casetest").exists();
    fs::remove_file(dir.join("CaseTest")).unwrap();
    let manifest = ContentManifest { files: vec![
        FileMapping { filename: "A/file".into(), ..Default::default() },
        FileMapping { filename: "a/other".into(), ..Default::default() },
    ], ..Default::default() };
    let result = preflight_exact_destination(&manifest, dir.to_str().unwrap());
    assert_eq!(result.is_err(), insensitive);
    if let Err(error) = result { assert!(error.contains("case-distinct")); }
    assert_eq!(fs::read_dir(&dir).unwrap().count(), 0);
    fs::remove_dir_all(dir).unwrap();
}

#[test]
fn relative_symlink_within_root_is_allowed() {
    let mut manifest = ContentManifest::default();
    manifest.files.push(crate::store_dl::steam::content_manifest::FileMapping {
        filename: "bin/tool".into(), linktarget: "../lib/tool".into(), ..Default::default()
    });
    assert!(plan_depot_write(&manifest, &[0; 32], 1, "/tmp/depot", 1).is_ok());
    manifest.files[0].linktarget = "../../outside".into();
    assert!(plan_depot_write(&manifest, &[0; 32], 1, "/tmp/depot", 1).is_err());
}

#[cfg(unix)]
#[test]
fn existing_symlink_parent_cannot_escape_root() {
    let dir = temp_dir("unsafe_link_parent");
    fs::create_dir_all(&dir).unwrap();
    std::os::unix::fs::symlink(std::env::temp_dir(), dir.join("escape")).unwrap();
    let mut manifest = ContentManifest::default();
    manifest.files.push(crate::store_dl::steam::content_manifest::FileMapping {
        filename: "escape/file".into(), ..Default::default()
    });
    assert!(plan_depot_write_with_policy(
        &manifest, &[0; 32], 1, dir.to_str().unwrap(), 1, FilenamePolicy::Exact,
    ).is_err());
    fs::remove_dir_all(dir).unwrap();
}
