//! Shell command risk classification used by the approval gate. Deliberately
//! conservative: anything not clearly read-only needs approval. This is a
//! safety net for an honest agent, not a sandbox against a hostile one.

const READONLY: &[&str] = &[
    "ls", "pwd", "cat", "head", "tail", "wc", "which", "uname", "whoami", "id", "df", "free", "ps",
    "rg", "fd", "find",
];

/// Splits on command separators and strips quoting, so `"-del"ete` is still seen.
fn segments(cmd: &str) -> Vec<Vec<String>> {
    cmd.split([';', '&', '|', '\n', '\r', '(', ')', '`'])
        .map(|seg| {
            seg.split_whitespace()
                .map(|t| t.chars().filter(|c| !matches!(c, '"' | '\'' | '\\')).collect::<String>())
                .filter(|t| !t.is_empty())
                .collect::<Vec<_>>()
        })
        .filter(|seg| !seg.is_empty())
        .collect()
}

fn base(token: &str) -> &str {
    token.rsplit('/').next().unwrap_or(token)
}

/// A short flag cluster such as `-rf` containing any of `letters`.
fn has_short(args: &[String], letters: &[char]) -> bool {
    args.iter()
        .any(|a| a.starts_with('-') && !a.starts_with("--") && a.contains(letters))
}

/// Recursive removal is only routine for a plain relative path below the cwd.
fn risky_target(path: &str) -> bool {
    path.starts_with(['/', '~', '$', '*', '.']) && !path.starts_with("./")
        || matches!(path, "./" | "./*" | "./.")
        || path.contains("..")
        || path.contains(".git")
        || path.contains('$')
}

fn destructive_segment(tokens: &[String]) -> bool {
    for (i, token) in tokens.iter().enumerate() {
        let args = &tokens[i + 1..];
        let has = |flag: &str| args.iter().any(|a| a == flag);
        let hit = match base(token) {
            "rm" => {
                (has("--recursive") || has_short(args, &['r', 'R']))
                    && args.iter().any(|a| !a.starts_with('-') && risky_target(a))
            }
            "git" => {
                (has("push")
                    && (has("--delete")
                        || has("--mirror")
                        || has_short(args, &['f', 'd'])
                        || args
                            .iter()
                            .any(|a| a.starts_with("--force") || a.starts_with(['+', ':']))))
                    || (has("reset") && has("--hard"))
                    || (has("clean") && (has("--force") || has_short(args, &['f'])))
            }
            "find" => has("-delete") || args.iter().any(|a| base(a) == "rm"),
            "dd" => args.iter().any(|a| a.starts_with("if=") || a.starts_with("of=")),
            "shutdown" | "reboot" | "poweroff" | "halt" => {
                i == 0 || matches!(base(&tokens[i - 1]), "sudo" | "systemctl")
            }
            name => name.starts_with("mkfs"),
        };
        if hit {
            return true;
        }
    }
    false
}

pub fn is_destructive_command(cmd: &str) -> bool {
    cmd.contains(":(){") || segments(cmd).iter().any(|s| destructive_segment(s))
}

pub fn is_readonly_command(cmd: &str) -> bool {
    let trimmed = cmd.trim();
    // Redirects, chaining, substitution and extra lines can all smuggle a write.
    if trimmed.contains(['>', '<', '|', ';', '&', '`', '\n', '\r']) || trimmed.contains("$(") {
        return false;
    }
    let Some(tokens) = segments(trimmed).into_iter().next() else {
        return false;
    };
    let (first, args) = (tokens[0].as_str(), &tokens[1..]);
    if !READONLY.contains(&first) {
        return false;
    }
    // These three can run or delete things; expansions could hide the flag.
    if matches!(first, "find" | "fd" | "rg") && trimmed.contains(['$', '{']) {
        return false;
    }
    match first {
        "find" => !args.iter().any(|a| {
            ["-delete", "-exec", "-ok", "-fprint", "-fls"]
                .iter()
                .any(|f| a.starts_with(f))
        }),
        "fd" => !(args.iter().any(|a| a.starts_with("--exec")) || has_short(args, &['x', 'X'])),
        "rg" => !args
            .iter()
            .any(|a| a.starts_with("--pre") || a.starts_with("--hostname-bin")),
        _ => true,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn writes_are_not_read_only() {
        for cmd in [
            "find . -delete",
            "find . -exec rm {} +",
            "find . '-del''ete'",
            "ls\nrm -r x",
            "ls & rm x",
            "fd -x rm",
            "rg --pre sh foo",
            "cat a > b",
        ] {
            assert!(!is_readonly_command(cmd), "{cmd}");
        }
        for cmd in ["ls -la", "find . -name '*.rs'", "rg -n todo src", "cat a.txt"] {
            assert!(is_readonly_command(cmd), "{cmd}");
        }
    }

    #[test]
    fn destructive_commands_are_caught() {
        for cmd in [
            "rm -rf ~",
            "rm -rf .",
            "rm -r -f /",
            "sudo rm -fr /etc",
            "bash -c \"rm -rf $HOME\"",
            "git push origin main --force",
            "git push origin +main",
            "git -C repo reset --hard",
            "find . -name x -delete",
            "echo ok && reboot",
        ] {
            assert!(is_destructive_command(cmd), "{cmd}");
        }
        for cmd in ["rm -rf target", "rm -rf ./build", "rm a.txt", "git push origin main", "grep reboot log"] {
            assert!(!is_destructive_command(cmd), "{cmd}");
        }
    }
}
