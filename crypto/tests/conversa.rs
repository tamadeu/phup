use phup_crypto::{Change, CryptoError, Device, Group, Invitee, derive_backup_key};

fn invitee(device: &Device, user: &str) -> Invitee {
    Invitee {
        user_id: user.into(),
        key_package: device.key_packages(1).unwrap().remove(0),
    }
}

fn read(device: &Device, group: &str, sealed: &[u8]) -> (String, String) {
    let opened = device.decrypt(group.into(), sealed.into()).unwrap();
    (opened.sender, String::from_utf8(opened.plaintext).unwrap())
}

fn pair() -> (Device, Device, Group, Group) {
    let ana = Device::create("ana".into(), "a1".into()).unwrap();
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let new = ana.create_group(vec![invitee(&beto, "beto")]).unwrap();
    let joined = beto.join_group(new.welcome, "ana".into(), true).unwrap();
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
    assert_eq!(beto.decrypt(id.clone(), sealed).unwrap().plaintext, secret);

    let sealed = beto.encrypt(id.clone(), b"anotado".to_vec()).unwrap();
    assert_eq!(read(&ana, &id, &sealed), ("beto".into(), "anotado".into()));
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
        let opened = beto.decrypt(group.id.clone(), last.clone()).unwrap();
        assert_eq!(opened.plaintext, [n]);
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
    assert_eq!(read(&beto, &group.id, &sealed).1, "oi");
}

#[test]
fn recusa_chaves_de_outra_pessoa() {
    let ana = Device::create("ana".into(), "a1".into()).unwrap();
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let eva = Device::create("eva".into(), "e1".into()).unwrap();

    assert!(ana.accepts(invitee(&beto, "beto")));
    assert!(!ana.accepts(invitee(&eva, "beto")));
    let result = ana.create_group(vec![invitee(&eva, "beto")]);
    assert!(matches!(result, Err(CryptoError::WrongPerson)));

    let new = eva.create_group(vec![invitee(&beto, "beto")]).unwrap();
    let result = beto.join_group(new.welcome, "ana".into(), true);
    assert!(matches!(result, Err(CryptoError::WrongPerson)));
}

#[test]
fn pacote_comum_serve_uma_vez_e_o_de_reserva_varias() {
    let beto = Device::create("beto".into(), "b1".into()).unwrap();
    let invite = |package: &Vec<u8>| {
        let ana = Device::create("ana".into(), "a1".into()).unwrap();
        let beto = Invitee {
            user_id: "beto".into(),
            key_package: package.clone(),
        };
        ana.create_group(vec![beto]).unwrap().welcome
    };
    let once = beto.key_packages(1).unwrap().remove(0);
    let (first, second) = (invite(&once), invite(&once));
    assert!(beto.join_group(first, "ana".into(), true).is_ok());
    assert!(beto.join_group(second, "ana".into(), true).is_err());

    let reserve = beto.last_resort_key_package().unwrap();
    for _ in 0..3 {
        assert!(
            beto.join_group(invite(&reserve), "ana".into(), true)
                .is_ok()
        );
    }
}

#[test]
fn codigo_de_seguranca_e_igual_nos_dois_lados_e_muda_com_o_aparelho() {
    let (ana, beto, at_ana, at_beto) = pair();
    let number = ana
        .safety_number("beto".into(), at_ana.members[0].key.clone())
        .unwrap();
    assert_eq!(
        number,
        beto.safety_number("ana".into(), at_beto.members[0].key.clone())
            .unwrap()
    );
    assert_eq!(number.split(' ').count(), 12);
    assert_eq!(number.len(), 71);

    let novo = Device::create("beto".into(), "b2".into()).unwrap();
    let new = ana.create_group(vec![invitee(&novo, "beto")]).unwrap();
    assert_ne!(
        number,
        ana.safety_number("beto".into(), new.group.members[0].key.clone())
            .unwrap()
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

#[test]
fn grupo_com_varias_pessoas_sabe_quem_escreveu() {
    let device = |name: &str| Device::create(name.into(), "1".into()).unwrap();
    let (ana, beto, caio) = (device("ana"), device("beto"), device("caio"));
    let new = ana
        .create_group(vec![invitee(&beto, "beto"), invitee(&caio, "caio")])
        .unwrap();
    let id = new.group.id;
    for person in [&beto, &caio] {
        let group = person
            .join_group(new.welcome.clone(), "ana".into(), false)
            .unwrap();
        assert_eq!((&group.id, group.members.len()), (&id, 2));
    }
    let sealed = caio.encrypt(id.clone(), b"cheguei".to_vec()).unwrap();
    for person in [&ana, &beto] {
        assert_eq!(
            read(person, &id, &sealed),
            ("caio".into(), "cheguei".into())
        );
    }

    // Quem saiu fica de fora do grupo seguinte; quem entrou não lê o anterior.
    let davi = device("davi");
    let next = ana
        .create_group(vec![invitee(&beto, "beto"), invitee(&davi, "davi")])
        .unwrap();
    beto.join_group(next.welcome.clone(), "ana".into(), false)
        .unwrap();
    assert!(
        caio.join_group(next.welcome.clone(), "ana".into(), false)
            .is_err()
    );
    davi.join_group(next.welcome, "ana".into(), false).unwrap();
    let sealed = ana
        .encrypt(next.group.id.clone(), b"novo".to_vec())
        .unwrap();
    assert_eq!(read(&davi, &next.group.id, &sealed).1, "novo");
    assert!(caio.decrypt(next.group.id, sealed).is_err());
    let old = ana.encrypt(id.clone(), b"velho".to_vec()).unwrap();
    assert!(davi.decrypt(id, old).is_err());
}

#[test]
fn recusa_convites_de_grupo_fora_do_combinado() {
    let device = |name: &str| Device::create(name.into(), "1".into()).unwrap();
    let (ana, beto, caio) = (device("ana"), device("beto"), device("caio"));
    let invite = || {
        ana.create_group(vec![invitee(&beto, "beto"), invitee(&caio, "caio")])
            .unwrap()
            .welcome
    };
    // Uma terceira pessoa em uma conversa a dois.
    assert!(beto.join_group(invite(), "ana".into(), true).is_err());
    // Convite atribuído a quem não o fez, mesmo sendo alguém do grupo.
    let result = beto.join_group(invite(), "caio".into(), false);
    assert!(matches!(result, Err(CryptoError::WrongPerson)));

    // Dois aparelhos da mesma pessoa: um deles poderia ser um espião.
    let outro = Device::create("beto".into(), "2".into()).unwrap();
    let twice = vec![invitee(&beto, "beto"), invitee(&outro, "beto")];
    ana.take_changes().unwrap();
    assert!(ana.create_group(twice).is_err());
    assert!(ana.take_changes().unwrap().is_empty());
}

#[test]
fn convite_do_maior_grupo_cabe_no_servidor() {
    let ana = Device::create("ana".into(), "1".into()).unwrap();
    let guests = (0..49)
        .map(|n| {
            // Os ids reais são UUIDs.
            let id = format!("00000000-0000-0000-0000-{n:012}");
            invitee(&Device::create(id.clone(), id.clone()).unwrap(), &id)
        })
        .collect();
    let size = ana.create_group(guests).unwrap().welcome.len();
    println!("convite para 49 pessoas: {size} bytes");
    assert!(size < 64 * 1024);
}

#[test]
fn chave_do_backup_depende_da_senha_e_do_sal_e_nunca_muda() {
    let key =
        |password: &str, salt: u8| derive_backup_key(password.into(), vec![salt; 16]).unwrap();
    let first = key("cavalo bateria grampo", 1);
    assert_ne!(first, key("cavalo bateria grampa", 1));
    assert_ne!(first, key("cavalo bateria grampo", 2));
    // Se este valor mudar, ninguém mais abre os backups que já existem.
    let hex: String = first.iter().map(|b| format!("{b:02x}")).collect();
    assert_eq!(
        hex,
        "0d5b75bec3b5c55db70857fac73fa956b877041cf50da5af89363e8dd88c4b0e"
    );
}
