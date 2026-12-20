use super::*;

#[test]
fn should_validate_distinct_accelerators_with_two_modifiers_and_supported_keys() {
    let pair = parse_pair(&ShortcutPair::default()).unwrap();
    assert_ne!(pair[0], pair[1]);
    assert!("Ctrl+Alt+9".parse::<Shortcut>().is_ok());
    assert!(parse_shortcut("Ctrl+Shift+F12").is_ok());

    for invalid in [
        "Alt+A",
        "Ctrl+Control+A",
        "Alt+Shift+Space",
        "Alt+Shift+F13",
        "Alt+Shift+é",
    ] {
        assert!(parse_shortcut(invalid).is_err(), "{invalid}");
    }
    assert!(parse_pair(&ShortcutPair {
        toggle: "Ctrl+Alt+A".into(),
        capture: "Control+Alt+KeyA".into(),
    })
    .is_err());
}

#[derive(Default)]
struct FakeRegistrar {
    registered: Vec<Shortcut>,
    rejected: Vec<Shortcut>,
}

impl Registrar for FakeRegistrar {
    fn register(&mut self, shortcut: Shortcut) -> Result<(), String> {
        if self.rejected.contains(&shortcut) {
            return Err("reserved".into());
        }
        assert!(!self.registered.contains(&shortcut));
        self.registered.push(shortcut);
        Ok(())
    }

    fn unregister(&mut self, shortcut: Shortcut) -> Result<(), String> {
        let index = self
            .registered
            .iter()
            .position(|key| *key == shortcut)
            .unwrap();
        self.registered.remove(index);
        Ok(())
    }
}

#[test]
fn should_restore_old_pair_when_second_registration_fails() {
    let old = parse_pair(&ShortcutPair::default()).unwrap();
    let new = [
        parse_shortcut("Ctrl+Alt+1").unwrap(),
        parse_shortcut("Ctrl+Alt+2").unwrap(),
    ];
    let mut registrar = FakeRegistrar {
        registered: old.to_vec(),
        rejected: vec![new[1]],
    };
    let mut registered = RegisteredShortcuts {
        active: old.map(Some),
        ..RegisteredShortcuts::default()
    };
    assert!(
        replace_pair(&mut registrar, &mut registered, new, || panic!(
            "must not persist"
        ))
        .is_err()
    );
    assert_eq!(registrar.registered, old);
    assert_eq!(registered.active, old.map(Some));
}

#[test]
fn should_restore_old_pair_when_persistence_fails() {
    let old = parse_pair(&ShortcutPair::default()).unwrap();
    let new = [old[1], old[0]];
    let mut registrar = FakeRegistrar {
        registered: old.to_vec(),
        rejected: vec![],
    };
    let mut registered = RegisteredShortcuts {
        active: old.map(Some),
        ..RegisteredShortcuts::default()
    };
    assert!(replace_pair(&mut registrar, &mut registered, new, || Err(
        "disk full".into()
    ))
    .is_err());
    assert_eq!(registrar.registered, old);
    assert_eq!(registered.active, old.map(Some));
}

#[test]
fn should_report_which_shortcut_could_not_be_restored() {
    let old = parse_pair(&ShortcutPair::default()).unwrap();
    let new = [
        parse_shortcut("Ctrl+Alt+1").unwrap(),
        parse_shortcut("Ctrl+Alt+2").unwrap(),
    ];
    let mut registrar = FakeRegistrar {
        registered: old.to_vec(),
        rejected: vec![new[1], old[0]],
    };
    let mut registered = RegisteredShortcuts {
        active: old.map(Some),
        ..RegisteredShortcuts::default()
    };
    let Err(PairChangeError::Rollback(message)) =
        replace_pair(&mut registrar, &mut registered, new, || {
            panic!("must not persist")
        })
    else {
        panic!("expected a rollback error");
    };
    assert!(message.contains(&old[0].to_string()));
    assert_eq!(registered.active, [None, Some(old[1])]);
}
