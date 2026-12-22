use phup_crypto::{Change, CryptoError, Device, Group};

fn pair() -> (Device, Device, Group, Group) {
    let ana = Device::create("ana".into(), "a1".into()).unwrap();
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let package = beto.key_packages(1).unwrap().remove(0);
    let new = ana.create_group(package, "beto".into()).unwrap();
    let joined = beto.join_group(new.welcome, "ana".into()).unwrap();
    (ana, beto, new.group, joined)
}

/// Aplica as mudanças como o banco do aparelho faz e reabre a partir dele.
fn reopen(device: &Device, saved: &mut Vec<Change>) -> Device {
    for change in device.take_changes().unwrap() {
        saved.retain(|s| s.key != change.key);
        if change.value.is_some() {
            saved.push(change);
        }
    }
    Device::load(saved.clone()).unwrap()
}

#[test]
fn conversa_nos_dois_sentidos() {
    let (ana, beto, at_ana, at_beto) = pair();
    assert_eq!(at_ana.id, at_beto.id);
    let id = at_ana.id;
    let secret = b"o segredo do bolo".to_vec();

    let sealed = ana.encrypt(id.clone(), secret.clone()).unwrap();
    assert!(!sealed.windows(secret.len()).any(|w| w == secret));
    assert_eq!(beto.decrypt(id.clone(), sealed).unwrap(), secret);

    let sealed = beto.encrypt(id.clone(), b"anotado".to_vec()).unwrap();
    assert_eq!(ana.decrypt(id, sealed).unwrap(), b"anotado");
}

#[test]
fn tamanho_das_mensagens_curtas_e_igual() {
    let (ana, _, group, _) = pair();
    let size = |text: &str| ana.encrypt(group.id.clone(), text.into()).unwrap().len();
    assert_eq!(size("sim"), size("talvez amanhã"));
}

#[test]
fn continua_depois_de_reabrir_e_nao_abre_duas_vezes() {
    let (ana, beto, group, _) = pair();
    let (mut at_ana, mut at_beto) = (Vec::new(), Vec::new());
    let (mut ana, mut beto) = (reopen(&ana, &mut at_ana), reopen(&beto, &mut at_beto));
    let mut last = Vec::new();
    for n in 0..20 {
        last = ana.encrypt(group.id.clone(), vec![n]).unwrap();
        ana = reopen(&ana, &mut at_ana);
        assert_eq!(beto.decrypt(group.id.clone(), last.clone()).unwrap(), [n]);
        beto = reopen(&beto, &mut at_beto);
    }
    assert!(beto.decrypt(group.id, last).is_err());
    assert!(beto.take_changes().unwrap().is_empty());
}

#[test]
fn recusa_conteudo_alterado_ou_de_outra_conversa() {
    let (ana, beto, group, _) = pair();
    let mut sealed = ana.encrypt(group.id.clone(), b"oi".to_vec()).unwrap();
    *sealed.last_mut().unwrap() ^= 1;
    assert!(beto.decrypt(group.id.clone(), sealed).is_err());
    assert!(beto.decrypt(group.id.clone(), b"lixo".to_vec()).is_err());

    let (eva, _, other, _) = pair();
    let foreign = eva.encrypt(other.id, b"oi".to_vec()).unwrap();
    assert!(beto.decrypt(group.id.clone(), foreign).is_err());

    // O que foi recusado não estraga a conversa.
    let sealed = ana.encrypt(group.id.clone(), b"oi".to_vec()).unwrap();
    assert_eq!(beto.decrypt(group.id, sealed).unwrap(), b"oi");
}

#[test]
fn recusa_chaves_de_outra_pessoa() {
    let ana = Device::create("ana".into(), "a1".into()).unwrap();
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let eva = Device::create("eva".into(), "e1".into()).unwrap();

    let package = eva.key_packages(1).unwrap().remove(0);
    let result = ana.create_group(package, "beto".into());
    assert!(matches!(result, Err(CryptoError::WrongPerson)));

    let package = beto.key_packages(1).unwrap().remove(0);
    let welcome = eva.create_group(package, "beto".into()).unwrap().welcome;
    let result = beto.join_group(welcome, "ana".into());
    assert!(matches!(result, Err(CryptoError::WrongPerson)));
}

#[test]
fn pacote_comum_serve_uma_vez_e_o_de_reserva_varias() {
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let invite = |package: &Vec<u8>| {
        let ana = Device::create("ana".into(), "a1".into()).unwrap();
        ana.create_group(package.clone(), "beto".into())
            .unwrap()
            .welcome
    };
    let once = beto.key_packages(1).unwrap().remove(0);
    let (first, second) = (invite(&once), invite(&once));
    assert!(beto.join_group(first, "ana".into()).is_ok());
    assert!(beto.join_group(second, "ana".into()).is_err());

    let reserve = beto.last_resort_key_package().unwrap();
    for _ in 0..3 {
        assert!(beto.join_group(invite(&reserve), "ana".into()).is_ok());
    }
}

#[test]
fn codigo_de_seguranca_e_igual_nos_dois_lados_e_muda_com_o_aparelho() {
    let (ana, beto, at_ana, at_beto) = pair();
    let number = ana.safety_number("beto".into(), at_ana.peer_key).unwrap();
    assert_eq!(
        number,
        beto.safety_number("ana".into(), at_beto.peer_key).unwrap()
    );
    assert_eq!(number.split(' ').count(), 12);
    assert_eq!(number.len(), 71);

    let novo = Device::create("beto".into(), "b2".into()).unwrap();
    let package = novo.key_packages(1).unwrap().remove(0);
    let group = ana.create_group(package, "beto".into()).unwrap().group;
    assert_ne!(
        number,
        ana.safety_number("beto".into(), group.peer_key).unwrap()
    );
}

#[test]
fn apagar_o_grupo_apaga_as_chaves() {
    let (ana, _, group, _) = pair();
    ana.take_changes().unwrap();
    ana.delete_group(group.id.clone()).unwrap();
    let result = ana.encrypt(group.id, b"oi".to_vec());
    assert!(matches!(result, Err(CryptoError::UnknownGroup)));
    assert!(
        ana.take_changes()
            .unwrap()
            .iter()
            .all(|c| c.value.is_none())
    );
}
