//! Criptografia de ponta a ponta do Phup, sobre MLS (RFC 9420) com a OpenMLS.
//!
//! Cada conversa usa um grupo MLS com um aparelho de cada participante. O grupo nunca muda de
//! participantes: quando alguém entra, sai ou troca de aparelho, ou depois de um tempo de uso,
//! a conversa passa para um grupo novo. Por isso, propostas e commits recebidos são sempre
//! recusados, e ninguém consegue incluir mais um aparelho em um grupo existente.
//!
//! O estado vive em memória. Quem chama deve gravar [`Device::take_changes`] na mesma
//! transação que o resultado da operação, antes de falar com o servidor.

use std::{
    collections::{HashMap, HashSet},
    sync::Mutex,
};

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

/// Pacote de chaves que o servidor entregou em nome de `user_id`.
#[derive(Clone, Debug, uniffi::Record)]
pub struct Invitee {
    pub user_id: String,
    pub key_package: Vec<u8>,
}

/// Outra pessoa do grupo.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct Member {
    pub user_id: String,
    /// Chave pública de identidade do aparelho dela. Se mudar, o aparelho mudou.
    pub key: String,
}

/// O grupo de uma conversa e quem mais está nele.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct Group {
    pub id: String,
    pub members: Vec<Member>,
}

#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct Opened {
    /// Quem escreveu, conferido pela assinatura.
    pub sender: String,
    pub plaintext: Vec<u8>,
}

#[derive(Clone, Debug, uniffi::Record)]
pub struct NewGroup {
    pub group: Group,
    /// Convite cifrado, que só os aparelhos convidados conseguem abrir.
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

    /// Diz se o pacote é válido e é mesmo da pessoa indicada. Em um grupo, quem publicar chaves
    /// estragadas fica de fora, em vez de impedir todo mundo de conversar.
    pub fn accepts(&self, invitee: Invitee) -> bool {
        self.lock().check_package(&invitee).is_ok()
    }

    /// Abre um grupo com os convidados. Cada pacote precisa ser mesmo da pessoa indicada.
    pub fn create_group(&self, invitees: Vec<Invitee>) -> Result<NewGroup> {
        self.lock().create_group(&invitees)
    }

    /// Entra no grupo de um convite feito por `sender`. Em uma conversa a dois, com `pair`,
    /// o grupo precisa ter só este aparelho e o de `sender`.
    pub fn join_group(&self, welcome: Vec<u8>, sender: String, pair: bool) -> Result<Group> {
        self.lock().join_group(&welcome, &sender, pair)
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
    pub fn decrypt(&self, group_id: String, ciphertext: Vec<u8>) -> Result<Opened> {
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

    fn check_package(&self, invitee: &Invitee) -> Result<KeyPackage> {
        let package = KeyPackageIn::tls_deserialize_exact_bytes(&invitee.key_package)
            .map_err(invalid)?
            .validate(self.provider.crypto(), ProtocolVersion::Mls10)
            .map_err(invalid)?;
        if package.ciphersuite() != SUITE {
            return Err(invalid("algoritmos não aceitos"));
        }
        if person(package.leaf_node().credential())? != invitee.user_id {
            return Err(CryptoError::WrongPerson);
        }
        Ok(package)
    }

    fn create_group(&self, invitees: &[Invitee]) -> Result<NewGroup> {
        let packages = invitees
            .iter()
            .map(|invitee| self.check_package(invitee))
            .collect::<Result<Vec<_>>>()?;
        let config = MlsGroupCreateConfig::builder()
            .ciphersuite(SUITE)
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .padding_size(PADDING)
            .use_ratchet_tree_extension(true)
            .build();
        let mut group = MlsGroup::new(&self.provider, &self.signer, &config, self.credential())
            .map_err(internal)?;
        let created = self.invite(&mut group, &packages);
        if created.is_err() {
            group.delete(self.provider.storage()).map_err(internal)?;
        }
        created
    }

    fn invite(&self, group: &mut MlsGroup, packages: &[KeyPackage]) -> Result<NewGroup> {
        let (_, welcome, _) = group
            .add_members(&self.provider, &self.signer, packages)
            .map_err(invalid)?;
        group
            .merge_pending_commit(&self.provider)
            .map_err(internal)?;
        Ok(NewGroup {
            group: self.describe(group)?,
            welcome: welcome.tls_serialize_detached().map_err(internal)?,
        })
    }

    fn join_group(&self, welcome: &[u8], sender: &str, pair: bool) -> Result<Group> {
        let message = MlsMessageIn::tls_deserialize_exact_bytes(welcome).map_err(invalid)?;
        let MlsMessageBodyIn::Welcome(welcome) = message.extract() else {
            return Err(invalid("não é um convite"));
        };
        let config = MlsGroupJoinConfig::builder()
            .wire_format_policy(PURE_CIPHERTEXT_WIRE_FORMAT_POLICY)
            .padding_size(PADDING)
            .use_ratchet_tree_extension(true)
            .build();
        let staged = StagedWelcome::new_from_welcome(&self.provider, &config, welcome, None)
            .map_err(invalid)?;
        let author = person(staged.welcome_sender().map_err(invalid)?.credential());
        let mut group = staged.into_group(&self.provider).map_err(invalid)?;
        let checked = self.describe(&group).and_then(|described| {
            if group.ciphersuite() != SUITE {
                Err(invalid("algoritmos não aceitos"))
            } else if author? != sender {
                Err(CryptoError::WrongPerson)
            } else if pair && described.members.len() != 1 {
                Err(invalid("a conversa não tem exatamente dois aparelhos"))
            } else {
                Ok(described)
            }
        });
        if checked.is_err() {
            group.delete(self.provider.storage()).map_err(internal)?;
        }
        checked
    }

    /// Lista as outras pessoas e confirma que cada uma, inclusive esta, tem um aparelho só.
    fn describe(&self, group: &MlsGroup) -> Result<Group> {
        let mut seen = HashSet::from([self.identity.user_id.clone()]);
        let mut members = Vec::new();
        for member in group.members() {
            if member.index == group.own_leaf_index() {
                if member.signature_key != self.identity.public_key {
                    return Err(CryptoError::WrongPerson);
                }
                continue;
            }
            let user_id = person(&member.credential)?;
            if !seen.insert(user_id.clone()) {
                return Err(invalid("a mesma pessoa aparece duas vezes no grupo"));
            }
            members.push(Member {
                user_id,
                key: hex::encode(&member.signature_key),
            });
        }
        Ok(Group {
            id: hex::encode(group.group_id().as_slice()),
            members,
        })
    }

    fn group(&self, id: &str) -> Result<MlsGroup> {
        let id = GroupId::from_slice(&hex::decode(id).map_err(invalid)?);
        MlsGroup::load(self.provider.storage(), &id)
            .map_err(internal)?
            .ok_or(CryptoError::UnknownGroup)
    }

    fn decrypt(&self, group_id: &str, ciphertext: &[u8]) -> Result<Opened> {
        let mut group = self.group(group_id)?;
        let message = MlsMessageIn::tls_deserialize_exact_bytes(ciphertext)
            .map_err(invalid)?
            .try_into_protocol_message()
            .map_err(invalid)?;
        let processed = group
            .process_message(&self.provider, message)
            .map_err(invalid)?;
        let sender = person(processed.credential())?;
        match processed.into_content() {
            ProcessedMessageContent::ApplicationMessage(message) => Ok(Opened {
                sender,
                plaintext: message.into_bytes(),
            }),
            _ => Err(invalid("só mensagens são aceitas em um grupo pronto")),
        }
    }
}

/// Transforma a senha do backup em uma chave de 32 bytes, com Argon2id. O custo é alto de
/// propósito: quem tiver uma cópia do servidor paga esse preço a cada senha que tentar.
/// Mudar estes valores impede abrir os backups antigos.
#[uniffi::export]
pub fn derive_backup_key(password: String, salt: Vec<u8>) -> Result<Vec<u8>> {
    use argon2::{Algorithm, Argon2, Params, Version};
    let params = Params::new(64 * 1024, 3, 1, Some(32)).map_err(internal)?;
    let mut key = vec![0; 32];
    Argon2::new(Algorithm::Argon2id, Version::V0x13, params)
        .hash_password_into(password.as_bytes(), &salt, &mut key)
        .map_err(invalid)?;
    Ok(key)
}

/// A pessoa dona de uma credencial, que tem a forma `pessoa/aparelho`.
fn person(credential: &Credential) -> Result<String> {
    let basic = BasicCredential::try_from(credential.clone()).map_err(invalid)?;
    let identity = std::str::from_utf8(basic.identity()).map_err(invalid)?;
    match identity.split_once('/') {
        Some((user, _)) => Ok(user.into()),
        None => Err(CryptoError::WrongPerson),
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
