package org.fuin.porelo.ecosystem.maven;

import java.util.Set;

/** The names a script may call that no package needs to be named for. */
final class ShellPrograms {
    /** What bash 5.2 runs itself: its builtins and reserved words, as its compgen lists them. */
    static final Set<String> BUILT_IN =
            Set.of(
                    """
                            ! . : [ [[ ]] alias bg bind break builtin caller case cd command
                            compgen complete compopt continue coproc declare dirs disown do done
                            echo elif else enable esac eval exec exit export false fc fg fi for
                            function getopts hash help history if in jobs kill let local logout
                            mapfile popd printf pushd pwd read readarray readonly return select
                            set shift shopt source suspend test then time times trap true type
                            typeset ulimit umask unalias unset until wait while { }
                            """
                            .split("\\s+"));

    /**
     * The programs of Ubuntu 24.04's essential packages, which every image has, as dpkg lists their
     * files; with awk, which base-files depends on, and the which of debianutils.
     */
    static final Set<String> ESSENTIAL =
            Set.of(
                    """
                            [ add-shell addpart agetty arch awk b2sum base32 base64 basename
                            basenc bash bashbug blkdiscard blkid blkzone blockdev captoinfo cat
                            chcon chcpu chgrp chmem chmod choom chown chroot chrt cksum clear
                            clear_console cmp comm cp csplit ctrlaltdel cut dash date dd
                            deb-systemd-helper deb-systemd-invoke delpart df diff diff3 dir
                            dircolors dirname dmesg dnsdomainname domainname dpkg dpkg-deb
                            dpkg-divert dpkg-maintscript-helper dpkg-query dpkg-realpath
                            dpkg-split dpkg-statoverride dpkg-trigger du echo egrep env expand
                            expr factor faillog fallocate false fgrep find findfs findmnt flock
                            fmt fold fsck fsck.cramfs fsck.minix fsfreeze fstab-decode fstrim
                            getconf getent getopt getty grep groups gunzip gzexe gzip hardlink
                            head hostid hostname i386 iconv iconvconfig id infocmp infotocap
                            install installkernel invoke-rc.d ionice ipcmk ipcrm ipcs ischroot
                            isosize join killall5 last lastb lastlog ld.so ldattach ldconfig
                            ldconfig.real ldd link linux32 linux64 ln locale locale-check
                            localedef logger login logname ls lsblk lscpu lsipc lslocks lslogins
                            lsmem lsns mcookie md5sum md5sum.textutils mesg mkdir mkfifo mkfs
                            mkfs.bfs mkfs.cramfs mkfs.minix mknod mkswap mktemp more mountpoint
                            mv namei nawk newgrp nice nisdomainname nl nohup nologin nproc
                            nsenter numfmt od partx paste pathchk perl perl5.38.2 pidof pinky
                            pivot_root pldd pr printenv printf prlimit ptx pwd rbash readlink
                            readprofile realpath remove-shell rename.ul renice reset resizepart
                            rev rgrep rm rmdir rmt-tar rtcwake run-parts runcon runuser savelog
                            script scriptlive scriptreplay sdiff sed seq service setarch setpriv
                            setsid setterm sg sh sha1sum sha224sum sha256sum sha384sum sha512sum
                            shred shuf sleep sort split start-stop-daemon stat stdbuf stty su
                            sulogin sum swaplabel switch_root sync tabs tac tail tar tarcat
                            taskset tee tempfile test tic timeout toe touch tput tr true
                            truncate tset tsort tty tzselect uclampset uname uncompress unexpand
                            uniq unlink unshare update-alternatives update-passwd update-rc.d
                            update-shells users utmpdump vdir wall wc wdctl whereis which
                            which.debianutils who whoami wipefs x86_64 xargs yes ypdomainname
                            zcat zcmp zdiff zdump zegrep zfgrep zforce zgrep zic zless zmore
                            znew zramctl
                            """
                            .split("\\s+"));

    /**
     * What a JDK brings that a build's script calls, and Maven, whose packages are named already.
     */
    static final Set<String> JDK_AND_MAVEN =
            Set.of(
                    "java",
                    "javac",
                    "javadoc",
                    "javap",
                    "jar",
                    "jarsigner",
                    "jcmd",
                    "jdeps",
                    "jlink",
                    "jmod",
                    "jpackage",
                    "jshell",
                    "keytool",
                    "mvn",
                    "mvnw",
                    "mvnd");

    private ShellPrograms() {}
}
