//! Real Linux PTY (`/dev/ptmx`) Interactive Terminal Manager for SevensinsCode.

use crate::config::DaemonPaths;
use serde::Serialize;
use std::ffi::CString;
use std::os::fd::RawFd;
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::sync::broadcast;

#[derive(Debug, Clone, Serialize)]
pub struct TerminalSnapshot {
    pub session_id: String,
    pub running: bool,
    pub exit_code: Option<i32>,
    pub cwd: String,
    pub cols: u16,
    pub rows: u16,
    pub output: String,
}

struct ActivePty {
    session_id: String,
    master_fd: RawFd,
    child_pid: i32,
    cwd: String,
    cols: u16,
    rows: u16,
    running: Arc<AtomicBool>,
    exit_code: Arc<Mutex<Option<i32>>>,
    transcript: Arc<Mutex<String>>,
}

impl ActivePty {
    fn snapshot(&self) -> TerminalSnapshot {
        TerminalSnapshot {
            session_id: self.session_id.clone(),
            running: self.running.load(Ordering::Relaxed),
            exit_code: *self.exit_code.lock().unwrap(),
            cwd: self.cwd.clone(),
            cols: self.cols,
            rows: self.rows,
            output: self.transcript.lock().unwrap().clone(),
        }
    }

    fn stop(&self) {
        self.running.store(false, Ordering::Relaxed);
        if self.child_pid > 1 {
            unsafe {
                let _ = libc::kill(-self.child_pid, libc::SIGTERM);
                let _ = libc::kill(self.child_pid, libc::SIGTERM);
            }
            std::thread::sleep(Duration::from_millis(60));
            unsafe {
                let _ = libc::kill(-self.child_pid, libc::SIGKILL);
                let _ = libc::kill(self.child_pid, libc::SIGKILL);
            }
        }
        if self.master_fd >= 0 {
            unsafe {
                let _ = libc::close(self.master_fd);
            }
        }
    }
}

pub struct PtyManager {
    paths: DaemonPaths,
    active: Mutex<Option<ActivePty>>,
    updates: broadcast::Sender<TerminalSnapshot>,
}

impl PtyManager {
    pub fn new(paths: DaemonPaths) -> Arc<Self> {
        let (updates, _) = broadcast::channel(128);
        Arc::new(Self {
            paths,
            active: Mutex::new(None),
            updates,
        })
    }

    pub fn subscribe(&self) -> broadcast::Receiver<TerminalSnapshot> {
        self.updates.subscribe()
    }

    pub fn start(&self, cwd_opt: Option<&str>, cols: u16, rows: u16) -> Result<TerminalSnapshot, String> {
        self.stop();

        let cols = cols.clamp(40, 220);
        let rows = rows.clamp(12, 80);
        let cwd = cwd_opt
            .map(str::trim)
            .filter(|s| !s.is_empty() && Path::new(s).is_dir())
            .map(String::from)
            .unwrap_or_else(|| self.paths.default_workspace().to_string_lossy().to_string());

        let (master_fd, child_pid) = spawn_bash_pty(&cwd, &self.paths.home_dir, cols, rows)?;
        let session_id = format!("pty-{}", &uuid::Uuid::new_v4().to_string()[..10]);
        let running = Arc::new(AtomicBool::new(true));
        let exit_code = Arc::new(Mutex::new(None));
        let transcript = Arc::new(Mutex::new(String::new()));

        let r_flag = Arc::clone(&running);
        let r_exit = Arc::clone(&exit_code);
        let r_buf = Arc::clone(&transcript);
        let r_tx = self.updates.clone();
        let r_sid = session_id.clone();
        let r_cwd = cwd.clone();
        let r_cols = Arc::new(Mutex::new((cols, rows)));
        let r_cols_reader = Arc::clone(&r_cols);
        std::thread::spawn(move || {
            let mut buf = [0u8; 4096];
            while r_flag.load(Ordering::Relaxed) {
                let mut pfd = libc::pollfd {
                    fd: master_fd,
                    events: libc::POLLIN,
                    revents: 0,
                };
                let ready = unsafe { libc::poll(&mut pfd, 1, 80) };
                if ready > 0 && (pfd.revents & libc::POLLIN) != 0 {
                    let n = unsafe {
                        libc::read(master_fd, buf.as_mut_ptr() as *mut libc::c_void, buf.len())
                    };
                    if n <= 0 {
                        break;
                    }
                    let chunk = sanitize_pty_chunk(&String::from_utf8_lossy(&buf[..n as usize]));
                    let snap_out = if let Ok(mut g) = r_buf.lock() {
                        g.push_str(&chunk);
                        if g.len() > 96_000 {
                            let mut cut = g.len() - 64_000;
                            while cut < g.len() && !g.is_char_boundary(cut) {
                                cut += 1;
                            }
                            g.drain(..cut);
                        }
                        g.clone()
                    } else {
                        String::new()
                    };
                    let (cur_c, cur_r) = r_cols_reader.lock().map(|g| *g).unwrap_or((cols, rows));
                    let _ = r_tx.send(TerminalSnapshot {
                        session_id: r_sid.clone(),
                        running: true,
                        exit_code: None,
                        cwd: r_cwd.clone(),
                        cols: cur_c,
                        rows: cur_r,
                        output: snap_out,
                    });
                } else if ready > 0 && (pfd.revents & (libc::POLLHUP | libc::POLLERR)) != 0 {
                    break;
                }
            }
            let mut status: libc::c_int = 0;
            let _ = unsafe { libc::waitpid(child_pid, &mut status, libc::WNOHANG) };
            let code = if libc::WIFEXITED(status) {
                libc::WEXITSTATUS(status)
            } else {
                0
            };
            if let Ok(mut g) = r_exit.lock() {
                *g = Some(code);
            }
            r_flag.store(false, Ordering::Relaxed);
            let snap_out = r_buf.lock().map(|g| g.clone()).unwrap_or_default();
            let (cur_c, cur_r) = r_cols_reader.lock().map(|g| *g).unwrap_or((cols, rows));
            let _ = r_tx.send(TerminalSnapshot {
                session_id: r_sid,
                running: false,
                exit_code: Some(code),
                cwd: r_cwd,
                cols: cur_c,
                rows: cur_r,
                output: snap_out,
            });
        });

        // Give bash a brief moment to emit initial prompt
        let deadline = Instant::now() + Duration::from_millis(120);
        while Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(20));
        }

        let active = ActivePty {
            session_id,
            master_fd,
            child_pid,
            cwd,
            cols,
            rows,
            running,
            exit_code,
            transcript,
        };
        let snap = active.snapshot();
        *self.active.lock().unwrap() = Some(active);
        let _ = self.updates.send(snap.clone());
        Ok(snap)
    }

    pub fn state(&self) -> Option<TerminalSnapshot> {
        self.active.lock().unwrap().as_ref().map(|a| a.snapshot())
    }

    pub fn write_raw(&self, data: &str) -> Result<(), String> {
        let guard = self.active.lock().unwrap();
        let active = guard.as_ref().ok_or_else(|| "No active terminal session".to_string())?;
        if !active.running.load(Ordering::Relaxed) {
            return Err("Terminal session has exited".to_string());
        }
        let bytes = data.as_bytes();
        let mut off = 0;
        while off < bytes.len() {
            let n = unsafe {
                libc::write(
                    active.master_fd,
                    bytes[off..].as_ptr() as *const libc::c_void,
                    bytes.len() - off,
                )
            };
            if n <= 0 {
                return Err("Failed writing to PTY".to_string());
            }
            off += n as usize;
        }
        Ok(())
    }

    pub fn send_input(&self, data: &str) -> Result<TerminalSnapshot, String> {
        self.write_raw(data)?;
        std::thread::sleep(Duration::from_millis(25));
        self.state().ok_or_else(|| "No active terminal session".to_string())
    }

    pub fn resize(&self, cols: u16, rows: u16) -> Result<(), String> {
        let mut guard = self.active.lock().unwrap();
        let active = guard.as_mut().ok_or_else(|| "No active terminal".to_string())?;
        active.cols = cols.clamp(40, 220);
        active.rows = rows.clamp(12, 80);
        let ws = libc::winsize {
            ws_row: active.rows as libc::c_ushort,
            ws_col: active.cols as libc::c_ushort,
            ws_xpixel: 0,
            ws_ypixel: 0,
        };
        unsafe {
            let _ = libc::ioctl(active.master_fd, libc::TIOCSWINSZ, &ws);
        }
        Ok(())
    }

    pub fn stop(&self) {
        if let Some(old) = self.active.lock().unwrap().take() {
            old.stop();
        }
    }
}

fn spawn_bash_pty(cwd: &str, home_dir: &Path, cols: u16, rows: u16) -> Result<(RawFd, i32), String> {
    let master_fd = unsafe { libc::posix_openpt(libc::O_RDWR | libc::O_NOCTTY) };
    if master_fd < 0 {
        return Err("posix_openpt failed".to_string());
    }
    unsafe {
        let _ = libc::fcntl(master_fd, libc::F_SETFD, libc::FD_CLOEXEC);
    }
    if unsafe { libc::grantpt(master_fd) } != 0 || unsafe { libc::unlockpt(master_fd) } != 0 {
        unsafe { libc::close(master_fd) };
        return Err("grantpt/unlockpt failed".to_string());
    }
    let ptr = unsafe { libc::ptsname(master_fd) };
    if ptr.is_null() {
        unsafe { libc::close(master_fd) };
        return Err("ptsname failed".to_string());
    }
    let slave_path = unsafe { std::ffi::CStr::from_ptr(ptr) }.to_owned();
    let slave_fd = unsafe { libc::open(slave_path.as_ptr(), libc::O_RDWR | libc::O_NOCTTY) };
    if slave_fd < 0 {
        unsafe { libc::close(master_fd) };
        return Err("open slave pty failed".to_string());
    }

    let ws = libc::winsize {
        ws_row: rows as libc::c_ushort,
        ws_col: cols as libc::c_ushort,
        ws_xpixel: 0,
        ws_ypixel: 0,
    };
    unsafe {
        let _ = libc::ioctl(master_fd, libc::TIOCSWINSZ, &ws);
        let _ = libc::ioctl(slave_fd, libc::TIOCSWINSZ, &ws);
    }

    let shell = if Path::new("/bin/bash").exists() { "/bin/bash" } else { "/bin/sh" };
    let c_shell = CString::new(shell).unwrap();
    let c_arg0 = CString::new(shell).unwrap();
    let c_arg1 = CString::new("-i").unwrap();
    let c_cwd = CString::new(cwd).unwrap_or_else(|_| CString::new("/root").unwrap());
    let c_home = CString::new(format!("HOME={}", home_dir.display())).unwrap();
    let c_term = CString::new("TERM=xterm-256color").unwrap();
    let c_colorterm = CString::new("COLORTERM=truecolor").unwrap();
    let c_clicolor = CString::new("CLICOLOR=1").unwrap();
    let c_lang = CString::new("LANG=C.UTF-8").unwrap();
    let c_path = CString::new("PATH=/root/.cargo/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin").unwrap();

    let pid = unsafe { libc::fork() };
    if pid < 0 {
        unsafe {
            libc::close(slave_fd);
            libc::close(master_fd);
        }
        return Err("fork failed".to_string());
    }
    if pid == 0 {
        unsafe {
            libc::setsid();
            libc::ioctl(slave_fd, libc::TIOCSCTTY, 0 as libc::c_int);
            libc::dup2(slave_fd, 0);
            libc::dup2(slave_fd, 1);
            libc::dup2(slave_fd, 2);
            if slave_fd > 2 {
                libc::close(slave_fd);
            }
            libc::close(master_fd);
            libc::chdir(c_cwd.as_ptr());
            let argv = [c_arg0.as_ptr(), c_arg1.as_ptr(), std::ptr::null()];
            let envp = [
                c_home.as_ptr(),
                c_term.as_ptr(),
                c_colorterm.as_ptr(),
                c_clicolor.as_ptr(),
                c_lang.as_ptr(),
                c_path.as_ptr(),
                std::ptr::null(),
            ];
            libc::execve(c_shell.as_ptr(), argv.as_ptr(), envp.as_ptr());
            libc::_exit(127);
        }
    }

    unsafe {
        libc::close(slave_fd);
    }
    Ok((master_fd, pid))
}

/// Preserves ANSI SGR color codes, carriage returns (\r), backspaces (\x08),
/// and screen/line erase CSI sequences (J/K/H) while stripping OSC title chatter
/// and private DEC mode toggles (?2004h, ?25h, etc.) so the client VT100
/// renderer displays crisp colors without duplicated prompts.
fn sanitize_pty_chunk(raw: &str) -> String {
    let mut out = String::with_capacity(raw.len());
    let mut chars = raw.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '\x1b' {
            match chars.peek().copied() {
                Some('[') => {
                    chars.next();
                    let mut seq = String::new();
                    let mut final_ch = '\0';
                    while let Some(ch) = chars.next() {
                        if ('@'..='~').contains(&ch) {
                            final_ch = ch;
                            break;
                        }
                        seq.push(ch);
                    }
                    // Keep SGR colors ('m'), erase/home ('J','K','H'), and cursor/edit controls ('A','B','C','D','G','P','@','X')
                    if matches!(final_ch, 'm' | 'J' | 'K' | 'H' | 'A' | 'B' | 'C' | 'D' | 'G' | 'P' | '@' | 'X')
                        && !seq.starts_with('?')
                    {
                        out.push('\x1b');
                        out.push('[');
                        out.push_str(&seq);
                        out.push(final_ch);
                    }
                }
                Some(']') => {
                    // Strip OSC window title sequences terminated by BEL or ST
                    chars.next();
                    while let Some(ch) = chars.next() {
                        if ch == '\x07' {
                            break;
                        }
                        if ch == '\x1b' && chars.peek() == Some(&'\\') {
                            chars.next();
                            break;
                        }
                    }
                }
                Some('(') | Some(')') => {
                    chars.next();
                    let _ = chars.next();
                }
                Some(_) => {
                    let _ = chars.next();
                }
                None => {}
            }
        } else if c != '\x07' {
            out.push(c);
        }
    }
    out
}
