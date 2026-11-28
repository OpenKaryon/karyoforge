# Binary format icon fixture

`variants.bcf` is a small synthetic BCF 2.2 file generated with bcftools 1.16.
Its header contains invented chr1 variants and no machine paths or command
metadata. Icon checks use this real BGZF binary alongside the existing real
BAM and CRAM fixtures. H5AD icon checks use only the eight-byte HDF5 signature;
they do not claim matrix parsing. File identity must not decode these inputs.
