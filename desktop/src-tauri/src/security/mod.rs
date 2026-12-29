use crate::protocol::*;
use anyhow::{ensure, Result};
use ring::{
    rand::SystemRandom,
    signature::{self, EcdsaKeyPair, KeyPair},
};
use tokio_rustls::{
    rustls::{
        pki_types::{CertificateDer, PrivatePkcs8KeyDer},
        ClientConfig, RootCertStore, ServerConfig,
    },
    TlsAcceptor, TlsConnector,
};

pub struct Identity {
    pub id: String,
    pub cert: String,
    pub public: String,
    key: EcdsaKeyPair,
    pub tls: TlsAcceptor,
}
impl Identity {
    pub fn open() -> Result<Self> {
        let entry = keyring::Entry::new("com.unify.continuity", "identity-v1")?;
        let bytes = match entry.get_secret() {
            Ok(b) => b,
            Err(keyring::Error::NoEntry) => {
                let ck = generate()?;
                let b = serde_json::to_vec(&(
                    encode(ck.signing_key.serialize_der()),
                    encode(ck.cert.der()),
                ))?;
                entry.set_secret(&b)?;
                b
            }
            Err(e) => return Err(e.into()),
        };
        let (key, cert): (String, String) = serde_json::from_slice(&bytes)?;
        Self::from_der(decode(&key)?, cert)
    }
    pub fn from_der(bytes: Vec<u8>, cert: String) -> Result<Self> {
        let key = EcdsaKeyPair::from_pkcs8(
            &signature::ECDSA_P256_SHA256_ASN1_SIGNING,
            &bytes,
            &SystemRandom::new(),
        )
        .map_err(|_| anyhow::anyhow!("identity unavailable"))?;
        let public = encode(key.public_key());
        let id = hash(key.public_key());
        let cfg = ServerConfig::builder_with_provider(
            tokio_rustls::rustls::crypto::ring::default_provider().into(),
        )
        .with_safe_default_protocol_versions()?
        .with_no_client_auth()
        .with_single_cert(
            vec![CertificateDer::from(decode(&cert)?)],
            PrivatePkcs8KeyDer::from(bytes).into(),
        )?;
        Ok(Self {
            id,
            cert,
            public,
            key,
            tls: TlsAcceptor::from(std::sync::Arc::new(cfg)),
        })
    }
    pub fn sign(&self, msg: &str) -> Result<String> {
        Ok(encode(
            self.key
                .sign(&SystemRandom::new(), msg.as_bytes())
                .map_err(|_| anyhow::anyhow!("signing failed"))?,
        ))
    }
}
pub fn connector(cert: &str) -> Result<TlsConnector> {
    let mut roots = RootCertStore::empty();
    roots.add(CertificateDer::from(decode(cert)?))?;
    Ok(TlsConnector::from(std::sync::Arc::new(
        ClientConfig::builder_with_provider(
            tokio_rustls::rustls::crypto::ring::default_provider().into(),
        )
        .with_safe_default_protocol_versions()?
        .with_root_certificates(roots)
        .with_no_client_auth(),
    )))
}
pub fn proof(nonce: &str, server: &str, client: &str) -> String {
    format!("unify/1|{nonce}|{server}|{client}")
}
pub fn verify(id: &str, key: &str, msg: &str, sig: &str) -> Result<()> {
    let b = decode(key)?;
    ensure!(b.len() == 65 && hash(&b) == id);
    signature::UnparsedPublicKey::new(&signature::ECDSA_P256_SHA256_ASN1, b)
        .verify(msg.as_bytes(), &decode(sig)?)
        .map_err(|_| anyhow::anyhow!("invalid proof"))
}
#[cfg(test)]
pub fn test_id() -> Identity {
    let ck = generate().unwrap();
    Identity::from_der(ck.signing_key.serialize_der(), encode(ck.cert.der())).unwrap()
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn challenge() {
        let a = test_id();
        let sig = a.sign("abc").unwrap();
        assert!(verify(&a.id, &a.public, "abc", &sig).is_ok());
        assert!(verify(&a.id, &a.public, "def", &sig).is_err());
        assert!(verify("other", &a.public, "abc", &sig).is_err());
    }
}
fn generate() -> Result<rcgen::CertifiedKey<rcgen::KeyPair>> {
    let signing_key = rcgen::KeyPair::generate_for(&rcgen::PKCS_ECDSA_P256_SHA256)?;
    let cert =
        rcgen::CertificateParams::new(vec!["unify.local".into()])?.self_signed(&signing_key)?;
    Ok(rcgen::CertifiedKey { signing_key, cert })
}
