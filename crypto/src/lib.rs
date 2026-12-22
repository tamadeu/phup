//! Criptografia de ponta a ponta do Phup, sobre MLS (RFC 9420) com a OpenMLS.
//!
//! Cada conversa usa um grupo MLS com exatamente dois aparelhos. O grupo nunca muda de
//! participantes: quando alguém troca de aparelho, ou depois de um tempo de uso, a conversa
//! passa para um grupo novo. Por isso, propostas e commits recebidos são sempre recusados,
//! e ninguém consegue incluir um terceiro aparelho em uma conversa existente.
//!
//! O estado vive em memória. Quem chama deve gravar [`Device::take_changes`] na mesma
//! transação que o resultado da operação, antes de falar com o servidor.

use std::{collections::HashMap, sync::Mutex};

use openmls::prelude::{tls_codec::Serialize as _, *};
use openmls_basic_credential::SignatureKeyPair;
use openmls_rust_crypto::OpenMlsRustCrypto;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

uniffi::setup_scaffolding!();

const SUITE: Ciphersuite = Ciphersuite::MLS_128_DHKEMX25519_CHACHA20POLY1305_SHA256_Ed25519;
const IDENTITY_KEY: &[u8] = b"phup/identity";
/// Completa as mensagens até múltiplos deste tamanho, para o comprimento revelar menos.
const PADDING: usize = 128;

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CryptoError {
    /// O conteúdo não é válido, foi alterado ou não era para este aparelho.
    #[error("conteúdo inválido: {0}")]
    Invalid(String),
    /// As chaves não são da pessoa esperada.
    #[error("as chaves pertencem a outra pessoa")]
    WrongPerson,
    #[error("grupo desconhecido")]
    UnknownGroup,
    #[error("falha interna: {0}")]
    Internal(String),
}

type Result<T> = std::result::Result<T, CryptoError>;

fn invalid(error: impl std::fmt::Debug) -> CryptoError {
    CryptoError::Invalid(format!("{error:?}"))
}

fn internal(error: impl std::fmt::Debug) -> CryptoError {
    CryptoError::Internal(format!("{error:?}"))
}

/// Um valor do estado a gravar. Sem `value`, a chave deve ser apagada.
#[derive(Clone, Debug, uniffi::Record)]
pub struct Change {
    pub key: Vec<u8>,
    pub value: Option<Vec<u8>>,
}

/// O grupo de uma conversa e o aparelho que está do outro lado.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct Group {
    pub id: String,
    /// Chave pública de identidade do outro aparelho. Se mudar, o aparelho mudou.
    pub peer_key: String,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct NewGroup {
    pub group: Group,
    /// Convite cifrado, que só o outro aparelho consegue abrir.
    pub welcome: Vec<u8>,
}

#[derive(Serialize, Deserialize)]
struct Identity {
    user_id: String,
    device_id: String,
    public_key: Vec<u8>,
}

#[derive(uniffi::Object)]
pub struct Device(Mutex<Inner>);

struct Inner {
    provider: OpenMlsRustCrypto,
    signer: SignatureKeyPair,
    identity: Identity,
    saved: HashMap<Vec<u8>, Vec<u8>>,
}

#[uniffi::export]
impl Device {
    /// Cria as chaves de um aparelho que acabou de entrar.
    #[uniffi::constructor]
    pub fn create(user_id: String, device_id: String) -> Result<Self> {
        let provider = OpenMlsRustCrypto::default();
        let signer = SignatureKeyPair::new(SUITE.signature_algorithm()).map_err(internal)?;
        signer.store(provider.storage()).map_err(internal)?;
        let identity = Identity {
            user_id,
            device_id,
            public_key: signer.to_public_vec(),
        };
        let encoded = serde_json::to_vec(&identity).map_err(internal)?;
        let values = &provider.storage().values;
        values
            .write()
            .map_err(internal)?
            .insert(IDENTITY_KEY.to_vec(), encoded);
        Ok(Self(Mutex::new(Inner {
            provider,
            signer,
            identity,
            saved: HashMap::new(),
        })))
    }

    /// Reabre o aparelho a partir do que foi gravado.
    #[uniffi::constructor]
    pub fn load(entries: Vec<Change>) -> Result<Self> {
        let saved: HashMap<_, _> = entries
            .into_iter()
            .filter_map(|e| Some((e.key, e.value?)))
            .collect();
        let encoded = saved
            .get(IDENTITY_KEY)
            .ok_or_else(|| internal("estado sem identidade"))?;
        let identity: Identity = serde_json::from_slice(encoded).map_err(internal)?;
        let provider = OpenMlsRustCrypto::default();
        *provider.storage().values.write().map_err(internal)? = saved.clone();
        let signer = SignatureKeyPair::read(
            provider.storage(),
            &identity.public_key,
            SUITE.signature_algorithm(),
        )
        .ok_or_else(|| internal("chave de identidade não encontrada"))?;
        Ok(Self(Mutex::new(Inner {
            provider,
            signer,
            identity,
            saved,
        })))
    }

    /// O que mudou no estado desde a última chamada.
    pub fn take_changes(&self) -> Result<Vec<Change>> {
        self.lock().take_changes()
    }

    /// Pacotes de chaves públicas para o servidor entregar a quem quiser conversar.
    /// Cada um serve uma vez; o de reserva é usado quando os outros acabam.
    pub fn key_packages(&self, count: u32) -> Result<Vec<Vec<u8>>> {
        let inner = self.lock();
        (0..count).map(|_| inner.key_package(false)).collect()
    }

    pub fn last_resort_key_package(&self) -> Result<Vec<u8>> {
        self.lock().key_package(true)
    }

    /// Abre um grupo com o dono do pacote de chaves, que precisa ser `peer_user_id`.
    pub fn create_group(&self, key_package: Vec<u8>, peer_user_id: String) -> Result<NewGroup> {
        self.lock().create_group(&key_package, &peer_user_id)
    }

    /// Entra no grupo de um convite, que precisa ter só este aparelho e um de `peer_user_id`.
    pub fn join_group(&self, welcome: Vec<u8>, peer_user_id: String) -> Result<Group> {
        self.lock().join_group(&welcome, &peer_user_id)
    }

    pub fn encrypt(&self, group_id: String, plaintext: Vec<u8>) -> Result<Vec<u8>> {
        let inner = self.lock();
        let mut group = inner.group(&group_id)?;
        group
            .create_message(&inner.provider, &inner.signer, &plaintext)
            .map_err(internal)?
            .tls_serialize_detached()
            .map_err(internal)
    }

    /// Cada mensagem abre uma vez só: a chave dela é destruída em seguida.
    pub fn decrypt(&self, group_id: String, ciphertext: Vec<u8>) -> Result<Vec<u8>> {
        self.lock().decrypt(&group_id, &ciphertext)
    }

    pub fn delete_group(&self, group_id: String) -> Result<()> {
        let inner = self.lock();
        let mut group = inner.group(&group_id)?;
        group.delete(inner.provider.storage()).map_err(internal)
    }

    /// Sessenta números, iguais nos dois aparelhos se ninguém trocou as chaves no caminho.
    pub fn safety_number(&self, peer_user_id: String, peer_key: String) -> Result<String> {
        let inner = self.lock();
        let peer_key = hex::decode(peer_key).map_err(invalid)?;
        let mut halves = [
            fingerprint(&inner.identity.user_id, &inner.identity.public_key),
            fingerprint(&peer_user_id, &peer_key),
        ];
        halves.sort();
        Ok(halves.join(" "))
    }
}

impl Device {
    /// Uma falha inesperada em uma mensagem não pode travar todas as outras conversas.
    fn lock(&self) -> std::sync::MutexGuard<'_, Inner> {
        self.0
            .lock()
            .unwrap_or_else(|poisoned| poisoned.into_inner())
    }
}

impl Inner {
    fn take_changes(&mut self) -> Result<Vec<Change>> {
        let current = self
            .provider
            .storage()
            .values
            .read()
            .map_err(internal)?
            .clone();
        let changed = current
            .iter()
            .filter(|(key, value)| self.saved.get(*key) != Some(*value))
            .map(|(key, value)| Change {
                key: key.clone(),
                value: Some(value.clone()),
            });
        let removed = self
            .saved
            .keys()
            .filter(|key| !current.contains_key(*key))
            .map(|key| Change {
                key: key.clone(),
                value: None,
            });
        let changes = changed.chain(removed).collect();
        self.saved = current;
        Ok(changes)
    }

    fn credential(&self) -> CredentialWithKey {
        let name = format!("{}/{}", self.identity.user_id, self.identity.device_id);
        CredentialWithKey {
            credential: BasicCredential::new(name.into_bytes()).into(),
            signature_key: self.signer.to_public_vec().into(),
        }
    }

    fn key_package(&self, last_resort: bool) -> Result<Vec<u8>> {
        let mut builder = KeyPackage::builder();
        if last_resort {
            builder = builder.mark_as_last_resort();
        }
        builder
            .build(SUITE, &self.provider, &self.signer, self.credential())
            .map_err(internal)?
            .key_package()
            .tls_serialize_detached()
            .map_err(internal)
    }

    fn create_group(&self, key_package: &[u8], peer: &str) -> Result<NewGroup> {
        let key_package = KeyPackageIn::tls_deserialize_exact_bytes(key_package)
            .map_err(invalid)?
            .validate(self.provider.crypto(), ProtocolVersion::Mls10)
            .map_err(invalid)?;
        if key_package.ciphersuite() != SUITE {
            return Err(invalid("algoritmos não aceitos"));
        }
        check_person(key_package.leaf_node().credential(), peer)?;

        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(SUITE)
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .padding_size(PADDING)
            .use_ratchet_tree_extension(true)
            .build();
        let mut group = MlsGroup::new(&self.provider, &self.signer, &config, self.credential())
            .map_err(internal)?;
        let (_, welcome, _) = group
            .add_members(&self.provider, &self.signer, &[key_package])
            .map_err(invalid)?;
        group
            .merge_pending_commit(&self.provider)
            .map_err(internal)?;
        Ok(NewGroup {
            group: self.describe(&group, peer)?,
            welcome: welcome.tls_serialize_detached().map_err(internal)?,
        })
    }

    fn join_group(&self, welcome: &[u8], peer: &str) -> Result<Group> {
        let message = MlsMessageIn::tls_deserialize_exact_bytes(welcome).map_err(invalid)?;
        let MlsMessageBodyIn::Welcome(welcome) = message.extract() else {
            return Err(invalid("não é um convite"));
        };
        let config = MlsGroupJoinConfig::builder()
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .padding_size(PADDING)
            .use_ratchet_tree_extension(true)
            .build();
        let mut group = StagedWelcome::new_from_welcome(&self.provider, &config, welcome, None)
            .map_err(invalid)?
            .into_group(&self.provider)
            .map_err(invalid)?;
        let described = if group.ciphersuite() == SUITE {
            self.describe(&group, peer)
        } else {
            Err(invalid("algoritmos não aceitos"))
        };
        if described.is_err() {
            group.delete(self.provider.storage()).map_err(internal)?;
        }
        described
    }

    /// Confirma que o grupo tem só dois aparelhos: este e um da pessoa esperada.
    fn describe(&self, group: &MlsGroup, peer: &str) -> Result<Group> {
        let (own, others): (Vec<_>, Vec<_>) = group
            .members()
            .partition(|m| m.index == group.own_leaf_index());
        let ([own], [other]) = (own.as_slice(), others.as_slice()) else {
            return Err(invalid("o grupo não tem exatamente dois aparelhos"));
        };
        if own.signature_key != self.identity.public_key {
            return Err(CryptoError::WrongPerson);
        }
        check_person(&other.credential, peer)?;
        Ok(Group {
            id: hex::encode(group.group_id().as_slice()),
            peer_key: hex::encode(&other.signature_key),
        })
    }

    fn group(&self, id: &str) -> Result<MlsGroup> {
        let id = GroupId::from_slice(&hex::decode(id).map_err(invalid)?);
        MlsGroup::load(self.provider.storage(), &id)
            .map_err(internal)?
            .ok_or(CryptoError::UnknownGroup)
    }

    fn decrypt(&self, group_id: &str, ciphertext: &[u8]) -> Result<Vec<u8>> {
        let mut group = self.group(group_id)?;
        let message = MlsMessageIn::tls_deserialize_exact_bytes(ciphertext)
            .map_err(invalid)?
            .try_into_protocol_message()
            .map_err(invalid)?;
        let processed = group
            .process_message(&self.provider, message)
            .map_err(invalid)?;
        match processed.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => Ok(message.into_bytes()),
            _ => Err(invalid("só mensagens são aceitas em um grupo pronto")),
        }
    }
}

fn check_person(credential: &Credential, expected: &str) -> Result<()> {
    let basic = BasicCredential::try_from(credential.clone()).map_err(invalid)?;
    let identity = std::str::from_utf8(basic.identity()).map_err(invalid)?;
    match identity.split_once('/') {
        Some((user, _)) if user == expected => Ok(()),
        _ => Err(CryptoError::WrongPerson),
    }
}

/// Seis blocos de cinco números, a partir da pessoa e da chave do aparelho dela.
fn fingerprint(user_id: &str, public_key: &[u8]) -> String {
    let mut hash = Sha256::new();
    hash.update(b"phup/safety-number/v1");
    hash.update((user_id.len() as u64).to_be_bytes());
    hash.update(user_id);
    hash.update(public_key);
    hash.finalize()
        .as_chunks::<5>()
        .0
        .iter()
        .take(6)
        .map(|chunk| {
            let number = chunk.iter().fold(0u64, |n, byte| n << 8 | u64::from(*byte));
            format!("{:05}", number % 100_000)
        })
        .collect::<Vec<_>>()
        .join(" ")
}
