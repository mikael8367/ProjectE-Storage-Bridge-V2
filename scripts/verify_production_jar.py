#!/usr/bin/env python3
"""Reject the known unremapped cable method before an artifact is uploaded.

This is a targeted check for the crash, not a full compatibility test.
"""
import subprocess
import sys

CLASS = 'com.mikael8367.projectestoragebridge.block.BlockGreenStorageCable'
OWNER = 'net/minecraft/block/properties/PropertyBool.'
DESCRIPTOR = ':(Ljava/lang/String;)Lnet/minecraft/block/properties/PropertyBool;'


def main():
    if len(sys.argv) != 2:
        sys.exit('Expected exactly one JAR (multiple artifacts are unsafe).')
    result = subprocess.run(
        ['javap', '-classpath', sys.argv[1], '-c', '-p', CLASS],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
    )
    if result.returncode:
        sys.exit('Could not inspect cable bytecode: ' + result.stderr.strip())
    raw = OWNER + 'create' + DESCRIPTOR
    mapped = OWNER + 'func_177716_a' + DESCRIPTOR
    if raw in result.stdout or mapped not in result.stdout:
        sys.exit('Unsafe artifact: cable PropertyBool method is not remapped to SRG.')
    print('Cable PropertyBool call uses the Forge 1.12.2 SRG mapping.')


if __name__ == '__main__':
    main()
