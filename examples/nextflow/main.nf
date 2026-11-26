include { label } from './labels'

workflow MAIN {
    println label('sample')
}

workflow {
    MAIN()
}
