#[test]
fn supplied_manifest_is_validated_without_marking_a_depot_installed() {
    let dir = temp_dir("supplied_manifest");
    fs::create_dir_all(&dir).unwrap();
    let path = dir.join("100_555.manifest");
    fs::write(&path, raw_layout_manifest(100, 555, "empty.bin", 5)).unwrap();
    let depot = ResolvedDepotSpec {
        depot_id: 100,
        manifest_id: 555,
        supplied_manifest_path: Some(path.to_string_lossy().into_owned()),
        ..Default::default()
    };
    assert!(supplied_manifest(&depot).unwrap().is_some());
    assert!(!config_dir_path(&dir).exists());
    let wrong = ResolvedDepotSpec {
        manifest_id: 999,
        ..depot.clone()
    };
    assert!(supplied_manifest(&wrong).is_err());
    fs::write(&path, b"<html>not a manifest</html>").unwrap();
    assert!(supplied_manifest(&depot).is_err());
    let _ = fs::remove_dir_all(dir);
}

#[test]
fn supplied_manifest_is_promoted_only_after_successful_install() {
    let dir = temp_dir("supplied_install");
    fs::create_dir_all(&dir).unwrap();
    let path = dir.join("supplied.manifest");
    let server = CContentServerDirectoryServerInfo {
        host: "unused.invalid".into(),
        https_support: "mandatory".into(),
        ..Default::default()
    };
    let depot = ResolvedDepotSpec {
        depot_id: 100,
        manifest_id: 555,
        depot_key: vec![1u8; 32],
        supplied_manifest_path: Some(path.to_string_lossy().into_owned()),
        ..Default::default()
    };
    fs::write(&path, raw_layout_manifest(100, 999, "empty.bin", 0)).unwrap();
    let failed = download_resolved_depots(
        dir.to_str().unwrap(),
        std::slice::from_ref(&depot),
        std::slice::from_ref(&server),
        "",
        true,
        2,
        2,
    );
    assert!(!failed.success);
    assert!(!DepotConfigStore::load(&config_dir_path(&dir)).is_installed(100, 555));
    let raw = raw_layout_manifest(100, 555, "empty.bin", 0);
    fs::write(&path, &raw).unwrap();
    let installed =
        download_resolved_depots(dir.to_str().unwrap(), &[depot], &[server], "", true, 2, 2);
    assert!(installed.success, "{}", installed.error);
    assert!(dir.join("empty.bin").is_file());
    let store = DepotConfigStore::load(&config_dir_path(&dir));
    assert!(store.is_installed(100, 555));
    assert_eq!(
        fs::read(store.completed_manifest_path(100, 555)).unwrap(),
        raw
    );
    assert_eq!(fs::read(&path).unwrap(), raw);
    let _ = fs::remove_dir_all(dir);
}

