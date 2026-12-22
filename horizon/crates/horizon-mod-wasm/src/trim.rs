//! Pojarush: leaves out of a member what nothing can reach, before it is compiled.
//!
//! Every mod carries the whole mod API, some 12 MB of code. Over a third of it is only there
//! because the SDK exports each function, and the linker gives most of those to no other member
//! (`horizon.private`, link.rs). A phone takes seconds to compile a mod, so a function out of
//! reach gets a body that traps; every index stays as it was.
use std::collections::HashSet;
use wasmparser::{ElementItems, ExternalKind, Operator, Parser, Payload, TypeRef};

/// Part of the compiled code's cache key: raise it when [`trim`] makes something else.
pub(crate) const VERSION: u8 = 1;

/// No locals, `unreachable`, `end`.
const TRAP: [u8; 3] = [0x00, 0x00, 0x0b];
const CODE: u8 = 10;

#[derive(Default)]
struct Member {
    imported: u32,
    /// The names of functions it imports, which can be exports of its own (`GOT.func`).
    imports: HashSet<String>,
    exports: Vec<(String, u32)>,
    private: HashSet<String>,
    /// Functions reached without a name: the table's, the globals', the start.
    roots: Vec<u32>,
    /// Each function's body in the file and the functions it names.
    bodies: Vec<(std::ops::Range<usize>, Vec<u32>)>,
    /// The code section, its header included.
    code: Option<std::ops::Range<usize>>,
}

/// `bytes` with only the code in reach, or `None` when they are no member this can read (they are
/// compiled as they are).
pub(crate) fn trim(bytes: &[u8]) -> Option<Vec<u8>> {
    let member = read(bytes).ok()?;
    let code = member.code.clone()?;
    let kept = reached(&member);
    let mut section = Vec::with_capacity(code.len());
    number(&mut section, member.bodies.len());
    for ((body, _), kept) in member.bodies.iter().zip(kept) {
        let body = if kept { &bytes[body.clone()] } else { &TRAP };
        number(&mut section, body.len());
        section.extend_from_slice(body);
    }
    let mut out = Vec::with_capacity(bytes.len() - code.len() + section.len() + 8);
    out.extend_from_slice(&bytes[..code.start]);
    out.push(CODE);
    number(&mut out, section.len());
    out.extend_from_slice(&section);
    out.extend_from_slice(&bytes[code.end..]);
    Some(out)
}

fn read(bytes: &[u8]) -> wasmparser::Result<Member> {
    let mut member = Member::default();
    // Where the last section ended: the next one's header starts there.
    let mut end = 8;
    for payload in Parser::new(0).parse_all(bytes) {
        let payload = payload?;
        if let Some((id, range)) = payload.as_section() {
            if id == CODE {
                member.code = Some(end..range.end as usize);
            }
            end = range.end as usize;
        }
        match payload {
            Payload::ImportSection(section) => {
                for import in section.into_imports() {
                    let import = import?;
                    if matches!(import.ty, TypeRef::Func(_)) {
                        member.imported += 1;
                    }
                    member.imports.insert(import.name.to_owned());
                }
            }
            Payload::GlobalSection(section) => {
                for global in section {
                    for operator in global?.init_expr.get_operators_reader() {
                        if let Operator::RefFunc { function_index } = operator? {
                            member.roots.push(function_index);
                        }
                    }
                }
            }
            Payload::ExportSection(section) => {
                for export in section {
                    let export = export?;
                    if export.kind == ExternalKind::Func {
                        member.exports.push((export.name.to_owned(), export.index));
                    }
                }
            }
            Payload::StartSection { func, .. } => member.roots.push(func),
            Payload::ElementSection(section) => {
                for element in section {
                    match element?.items {
                        ElementItems::Functions(functions) => {
                            for function in functions {
                                member.roots.push(function?);
                            }
                        }
                        ElementItems::Expressions(_, expressions) => {
                            for expression in expressions {
                                for operator in expression?.get_operators_reader() {
                                    if let Operator::RefFunc { function_index } = operator? {
                                        member.roots.push(function_index);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Payload::CodeSectionEntry(body) => {
                let mut named = Vec::new();
                for operator in body.get_operators_reader()? {
                    if let Operator::Call { function_index }
                    | Operator::ReturnCall { function_index }
                    | Operator::RefFunc { function_index } = operator?
                    {
                        named.push(function_index);
                    }
                }
                let range = body.range();
                member
                    .bodies
                    .push((range.start as usize..range.end as usize, named));
            }
            Payload::CustomSection(section) if section.name() == "horizon.private" => {
                member.private = serde_json::from_slice(section.data()).unwrap_or_default();
            }
            _ => {}
        }
    }
    Ok(member)
}

/// Which of the member's own functions can run: what it exports to others or to the game, what
/// its table and its own imports name, and everything those call.
fn reached(member: &Member) -> Vec<bool> {
    let mut todo = member.roots.clone();
    todo.extend(
        member
            .exports
            .iter()
            // The game's entry points have plain names; only Rust's own symbols are left out.
            .filter(|(name, _)| {
                !name.starts_with("_R")
                    || !member.private.contains(name)
                    || member.imports.contains(name)
            })
            .map(|(_, index)| *index),
    );
    let mut kept = vec![false; member.bodies.len()];
    while let Some(index) = todo.pop() {
        let Some(own) = index.checked_sub(member.imported).map(|i| i as usize) else {
            continue;
        };
        if let Some(kept) = kept.get_mut(own)
            && !std::mem::replace(kept, true)
        {
            todo.extend(&member.bodies[own].1);
        }
    }
    kept
}

/// An unsigned LEB128.
fn number(out: &mut Vec<u8>, mut value: usize) {
    loop {
        let byte = (value & 0x7f) as u8;
        value >>= 7;
        if value == 0 {
            out.push(byte);
            return;
        }
        out.push(byte | 0x80);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn member(private: &[&str]) -> Vec<u8> {
        let mut bytes = wat::parse_str(
            r#"(module
                (import "horizon" "host" (func $host))
                (import "GOT.func" "_Rown" (global $own (mut i32)))
                (table 1 funcref)
                (func $entry (export "horizon_hook") (result i32) call $shared i32.const 1)
                (func $shared (export "_Rshared") call $host)
                (func $dead (export "_Rdead") call $deader)
                (func $deader (export "_Rdeader") (local i64) call $host)
                (func $public (export "_Rpublic") (result i32) i32.const 2)
                (func $own (export "_Rown") (result i32) i32.const 3)
                (func $in_table (result i32) i32.const 4)
                (elem (i32.const 0) $in_table)
                (memory 1)
                (data (i32.const 0) "kept"))"#,
        )
        .unwrap();
        let names = serde_json::to_vec(private).unwrap();
        let mut section = Vec::new();
        number(&mut section, "horizon.private".len());
        section.extend_from_slice(b"horizon.private");
        section.extend_from_slice(&names);
        bytes.push(0);
        number(&mut bytes, section.len());
        bytes.extend_from_slice(&section);
        bytes
    }

    #[test]
    fn only_code_out_of_reach_is_left_out() {
        let bytes = member(&["_Rshared", "_Rdead", "_Rdeader", "_Rown"]);
        let less = trim(&bytes).unwrap();
        wasmparser::Validator::new().validate_all(&less).unwrap();
        let before = read(&bytes).unwrap();
        let after = read(&less).unwrap();
        let same: Vec<bool> = before
            .bodies
            .iter()
            .zip(&after.bodies)
            .map(|((a, _), (b, _))| bytes[a.clone()] == less[b.clone()])
            .collect();
        assert_eq!(same, [true, true, false, false, true, true, true]);
        assert_eq!(less[after.bodies[2].0.clone()], TRAP);
        assert_eq!((before.exports, before.private), (after.exports, after.private));
        assert!(less.windows(4).any(|w| w == b"kept"));
    }

    /// Without the list, every export may be another member's.
    #[test]
    fn a_member_without_private_names_keeps_what_it_exports() {
        let bytes = member(&[]);
        assert_eq!(trim(&bytes).unwrap(), bytes);
    }

    #[test]
    fn what_is_no_module_is_left_alone() {
        assert_eq!(trim(b"not wasm"), None);
    }
}
