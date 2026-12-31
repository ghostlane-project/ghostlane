//! The daemon's `Routes` over the policy rules of `gl-routes`, and the one
//! tun (`gl_routes::tun::Tun`), which stays while lines change behind it.
//!
//! `watch` starts an address watcher that puts the own-address rules right
//! again (debounced, 500 ms) whenever an address comes or goes; `unwatch`
//! stops it and waits for a sync in flight, so the daemon can clear the rules
//! after it knowing none follows.

use std::collections::BTreeMap;
use std::net::IpAddr;
use std::sync::{Arc, Mutex};

use gl_routes::tun::{Tun as Device, TUN_NAME};
use gl_routes::{Manager, Watcher};

use super::Routes;

#[derive(Clone, Default)]
pub struct Tun(Arc<Mutex<Option<Device>>>);

impl Tun {
    fn held(&self) -> std::sync::MutexGuard<'_, Option<Device>> {
        self.0.lock().unwrap_or_else(|p| p.into_inner())
    }

    /// Sees that the interface stands for the engine of the user `uid`: the
    /// one that does is kept, else a new one is made behind the rules that
    /// stand.
    pub fn stand(&self, manager: &Arc<Manager>, uid: u32) -> Result<(), String> {
        let mut held = self.held();
        if held.as_ref().is_some_and(Device::alive) {
            return Ok(());
        }
        if let Some(old) = held.take() {
            old.abandon();
        }
        *held = Some(Device::make(Arc::clone(manager), uid)?);
        Ok(())
    }

    /// Routes the host into the interface once the engine holds it; see
    /// [`Device::route`]. `Ok(Some(..))` is what there is to say of names.
    pub fn route(&self, bypass_uid: Option<u32>) -> Result<Option<&'static str>, String> {
        let mut held = self.held();
        let device = held.as_mut().ok_or("there is no tun to route into")?;
        device.route(bypass_uid)?;
        Ok(device.names_note())
    }
}

pub struct RulesRoutes {
    manager: Arc<Manager>,
    watchers: Mutex<BTreeMap<usize, Watcher>>,
    tun: Tun,
    logf: Arc<dyn Fn(&str) + Send + Sync>,
}

impl RulesRoutes {
    /// Rules for a daemon whose tun is `ghostlane0`.
    pub fn new(logf: Arc<dyn Fn(&str) + Send + Sync>) -> RulesRoutes {
        RulesRoutes {
            manager: Arc::new(Manager::new(TUN_NAME)),
            watchers: Mutex::new(BTreeMap::new()),
            tun: Tun::default(),
            logf,
        }
    }

    /// The manager the tun's rules are put in with: the tun takes the same one.
    pub fn manager(&self) -> Arc<Manager> {
        Arc::clone(&self.manager)
    }

    /// Where the tun is kept.
    pub fn tun(&self) -> Tun {
        self.tun.clone()
    }
}

impl Routes for RulesRoutes {
    fn global_addresses(&self) -> Result<Vec<String>, String> {
        let addresses = self.manager.global_addresses().map_err(|e| e.to_string())?;
        Ok(addresses.iter().map(IpAddr::to_string).collect())
    }

    fn sync(&self, addresses: &[String]) -> Result<(), String> {
        let parsed = addresses
            .iter()
            .map(|a| a.parse::<IpAddr>().map_err(|e| format!("{a}: {e}")))
            .collect::<Result<Vec<_>, _>>()?;
        self.manager.sync(&parsed).map_err(|e| e.to_string())
    }

    fn clear(&self) -> Result<(), String> {
        self.manager.clear().map_err(|e| e.to_string())
    }

    fn cleanup_stale(&self) -> Result<(), String> {
        self.manager.cleanup_stale().map_err(|e| e.to_string())
    }

    fn install_kill_switch(&self, uid: i32) -> Result<(), String> {
        let uid = u32::try_from(uid).map_err(|_| format!("uid {uid}"))?;
        self.manager
            .install_kill_switch(uid)
            .map_err(|e| e.to_string())
    }

    fn remove_kill_switch(&self) -> Result<(), String> {
        self.manager.remove_kill_switch().map_err(|e| e.to_string())
    }

    fn close_tun(&self) {
        let held = self.tun.held().take();
        if let Some(device) = held {
            if let Err(err) = device.close() {
                (self.logf)(&format!("tun: {err}"));
            }
        }
        // rules a tun that failed to come back left behind
        if let Err(err) = self.manager.remove_tun_rules() {
            (self.logf)(&format!("tun rules: {err}"));
        }
    }

    fn tun_alive(&self) -> bool {
        self.tun.held().as_ref().is_none_or(Device::alive)
    }

    fn watch(&self, id: usize) -> Result<(), String> {
        let manager = Arc::clone(&self.manager);
        let logf = Arc::clone(&self.logf);
        let watcher = Watcher::start(move || {
            let result = manager
                .global_addresses()
                .and_then(|addresses| manager.sync(&addresses));
            if let Err(err) = result {
                logf(&format!("own-address rules: {err}"));
            }
        })
        .map_err(|e| e.to_string())?;
        self.watchers
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .insert(id, watcher);
        Ok(())
    }

    fn unwatch(&self, id: usize) -> Result<(), String> {
        // dropped outside the lock: it waits for the watcher's thread
        let watcher = self
            .watchers
            .lock()
            .unwrap_or_else(|p| p.into_inner())
            .remove(&id);
        drop(watcher);
        Ok(())
    }
}
